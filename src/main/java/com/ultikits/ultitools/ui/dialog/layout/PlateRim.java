package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.dialog.panel.PanelPack;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

/** Rounded scanlines share one zero-advance string per layer. The bitmap retains
 * the original silhouette when another pack replaces both text shaders. */
final class PlateRim {
    private final StringBuilder text = new StringBuilder();
    private int peak;

    void line(int y, int left, int right, int depth, int first, int last, boolean bottom) {
        if (y < -9 || y > 161) throw new LayoutRenderer.Failure("curve","Plate edge outside font range");
        int base = 0xe000+9*(y+9);
        int x = Math.max(left,-155);
        int end = Math.min(right,155);
        peak = Math.max(peak,end+1);
        move(x);
        edge(base,first,depth,x-left,false,bottom);
        // Opaque spans may overlap but never extend into the other corner.
        int middle = end-x-16;
        while (middle > 0) {
            int step = Math.min(8,middle);
            move(step-8);
            text.append((char)base);
            move(-1);
            middle -= step;
        }
        edge(base,last,depth,right-end,true,bottom);
        move(-end);
    }

    private void edge(int base, int radius, int depth, int clip, boolean right, boolean bottom) {
        if (depth >= radius) {
            text.append((char)base);
            move(-1);
            return;
        }
        int cut = Math.max(0,LayoutPaint.pad(radius,depth)-clip);
        // A shift of less than 1/8 px never moves a bitmap sample at GUI scale 1..4.
        int code = (bottom ? 256 : 0) + (right ? 128 : 0) + 32*clip + radius*(radius-1)/2 + depth + 1;
        fraction(-code);
        text.append((char)(base+(right && cut>0 ? 4+cut : cut)));
        fraction(code);
        move((right ? cut : 0)-1);
    }

    private void fraction(int n) {
        if (Math.abs(n)>=256) {
            int half = Integer.signum(n)*128;
            text.append((char)(0xec00+half)).append((char)(0xec00+half));
        }
        int remainder = n%256;
        if (remainder/16 != 0) text.append((char)(0xec00+remainder/16*16));
        if (remainder%16 != 0) text.append((char)(0xec00+remainder%16));
    }

    private void move(int dx) {
        if (dx!=0) text.append((char)(0xe800+dx));
    }

    void emit(LayoutRow row, int color) {
        if (text.isEmpty()) return;
        var value = Component.translatable("ultitools.l"+PanelPack.VERSION+".edges","",Component.text(text.toString()))
                .font(Key.key("ultitools",LayoutSprites.BASE+"rim")).color(TextColor.color(color));
        row.put(0,value,0,peak*4,-peak*4);
    }
}
