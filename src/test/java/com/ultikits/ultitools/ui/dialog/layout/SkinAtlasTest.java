package com.ultikits.ultitools.ui.dialog.layout;

import javax.imageio.ImageIO;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SkinAtlasTest {
    @Test void nativeRowsAndBothToggleLayersCarryDistinctTags() throws IOException {
        var image = ImageIO.read(getClass().getResource("/dialog-assets/control-faces.png"));
        for (int i=0; i<6; i++) assertEquals(0x5dad00+i,image.getRGB(i*139+(i==0 || i==3 ? 138 : 0),0));
    }

    @Test void bitmapRimStaysVisibleOverBothNativeButtonStates() throws IOException {
        var image = ImageIO.read(getClass().getResource("/dialog-assets/control-faces.png"));
        for (int x : new int[]{278, 555}) {
            var pixel = new java.awt.Color(image.getRGB(x, 10), true);
            int normal = Math.round(pixel.getRed() * pixel.getAlpha() / 255f);
            int hover = normal + 255 - pixel.getAlpha();
            assertEquals(150, normal);
            assertTrue(hover > normal && hover < 230, "Hovered rim: " + hover);
        }
    }

    @Test void allThreePlateLayersCarryDistinctTags() throws IOException {
        for (int n=1; n<=18; n++) {
            var image = ImageIO.read(getClass().getResource("/dialog-assets/plate/"+n+".png"));
            for (int i=0; i<3; i++) assertEquals(0x5dad06+i,image.getRGB(i*158+(i==2 ? 156 : 1),0));
        }
    }

    @Test void fieldMasksCarryRadiusAndLayer() throws IOException {
        var image = ImageIO.read(getClass().getResource("/dialog-assets/control-caps.png"));
        for (int i=0; i<54; i++) {
            assertEquals(0x5dad10+i/6,image.getRGB(i*9,132));
            assertEquals(0x5dad20+i%6,image.getRGB(i*9+1,132));
            assertEquals(0x5dad44,image.getRGB(i*9+2,132));
        }
    }

    @Test void mirroredCornersKeepTheFallbackCutAndReturnToTheSameCursor() {
        for (int y : new int[]{-9,17,161}) for (int r=1; r<=7; r++)
            for (int depth=0; depth<r; depth++) for (int clip=0; clip<4; clip++)
                for (boolean bottom : new boolean[]{false,true})
                    assertEquals(0,replayLine(y,r,depth,clip,bottom));
    }

    private static int replayLine(int y, int radius, int depth, int clip, boolean bottom) {
        var rim = new PlateRim();
        rim.line(y,-155-clip,155+clip,depth,radius,radius,bottom);
        var row = new LayoutRow(LayoutSprites.INSTANCE,0,false);
        rim.emit(row,0);
        var run = (net.kyori.adventure.text.TranslatableComponent)row.finish().children().getFirst();
        var text = ((net.kyori.adventure.text.TextComponent)run.arguments().getFirst().value()).content();
        int x = 0;
        int corners = 0;
        for (char c : text.toCharArray()) {
            if (c>=0xeb00) x += c-0xec00;
            else if (c>=0xe700) x += (c-0xe800)*4096;
            else {
                int cell = c-0xe000-9*(y+9);
                int offset = Math.floorMod(-x,4096);
                if (offset!=0) {
                    boolean right = corners++==1;
                    assertEquals(bottom,(offset&256)!=0);
                    assertEquals(right,(offset&128)!=0);
                    assertEquals(clip,offset/32%4);
                    assertEquals(depth+1+radius*(radius-1)/2,offset%32);
                    assertEquals((right ? 147 : -155)*4096,x+offset);
                    int cut = Math.max(0,LayoutPaint.pad(radius,depth)-clip);
                    assertEquals(right && cut>0 ? cut+4 : cut,cell);
                } else assertEquals(0,cell);
                x += (cell>4 ? 13-cell : 9)*4096;
            }
        }
        assertEquals(2,corners);
        return x;
    }
}
