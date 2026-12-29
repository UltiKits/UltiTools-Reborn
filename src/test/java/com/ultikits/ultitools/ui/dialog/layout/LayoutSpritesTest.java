package com.ultikits.ultitools.ui.dialog.layout;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LayoutSpritesTest {
    private final LayoutSprites sprites = LayoutSprites.INSTANCE;

    @Test void positions() {
        for (int w = 1; w <= 128; w *= 2) for (int h = 1; h <= 128; h *= 2) {
            String id = "solid/" + w + "x" + h;
            int base = Math.max(0, 7-h);
            for (int i = 0; i < 9; i++) {
                var tile = sprites.tile(id, i+base);
                assertEquals(4*(w+1), tile.advance4());
                var click = sprites.tile("click/"+w+"x"+h, i+base);
                assertEquals(w == 1 ? 4 : tile.advance4(), click.advance4());
                assertEquals(w,tile.width());
                assertEquals(h,tile.height());
                if (i < base) assertEquals(h, sprites.tile("paint/"+w+"x"+h, i).height());
            }
        }
        assertThrows(IllegalArgumentException.class, () -> sprites.tile("solid/1x1", 5));
        assertEquals(4, sprites.tile("click/1x64",0).advance4());
        assertEquals(132, sprites.tile("solid/32x16",-4).advance4());
        assertEquals(644, sprites.tile("full/5",0).advance4());
    }

    @Test void movement() {
        for (int i = -2609; i <= 2609; i++)
            assertEquals(i, sprites.move4(i).stream().mapToInt(LayoutSprites.Tile::advance4).sum());
    }
}
