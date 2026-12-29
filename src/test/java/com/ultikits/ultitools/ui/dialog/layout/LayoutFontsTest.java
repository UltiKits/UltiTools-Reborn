package com.ultikits.ultitools.ui.dialog.layout;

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
}
