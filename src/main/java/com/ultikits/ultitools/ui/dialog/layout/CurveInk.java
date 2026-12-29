package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.dialog.panel.PanelPack;
import com.ultikits.ultitools.ui.layout.Rect;
import java.util.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

/** A shape is a set of row-local, zero-advance strings. The bitmap's first scanline
 * survives without the shader. All other texels are below the vanilla cutoff. */
final class CurveInk {
    static final int CLEAR = -2;
    static final int SOLID = -1;
    private static final int CENTER = 144 << 12;
    private static final Key FONT = Key.key("ultitools", LayoutSprites.BASE+"edges");
    private static final String KEY = "ultitools.l"+PanelPack.VERSION+".edges";
    private final Map<Batch,Run> runs = new LinkedHashMap<>();
    private final Rect bounds;
    private final boolean label;

    private final LayoutPaint paint;
    private final List<Cell> cells = new ArrayList<>();
    private record Cell(int x, int y, int color, boolean fallback, int code, int layer) {}

    CurveInk(LayoutPaint paint, Rect bounds, boolean label) {
        this.paint = paint;
        paint.spend(bounds.width()*bounds.height(),0);
        this.bounds = bounds;
        this.label = label;
    }

    private record Batch(int row, int color, int layer) {}
    private record Glyph(int x, int advance, char value) {}

    void put(int x, int y, int color, boolean fallback, int code) {
        put(x,y,color,fallback,code,0);
    }

    void put(int x, int y, int color, boolean fallback, int code, int layer) {
        if (!fallback && code == CLEAR) return;
        // Reserve one glyph and a move per analytic sample before allocating it.
        paint.spend(1,code>=0 ? 6 : 0);
        cells.add(new Cell(x+bounds.x(),y+bounds.y(),color,fallback,code,layer));
    }

    private void place(Cell cell) {
        int x = cell.x;
        int y = cell.y;
        int code = cell.code;
        int row = paint.curveRow(x,y);
        int dy = label ? y-6 : y-9*row;
        if (dy < -6 || dy > 13) {
            if (cell.fallback) paint.place(new Rect(x,y,1,1),cell.color);
            return;
        }
        boolean fallback = cell.fallback;
        int color = cell.color;
        int layer = cell.layer;
        var run = runs.computeIfAbsent(new Batch(row,color,layer), k -> new Run());
        int base = 0xe000 + (dy+6)*280;
        if (fallback || code == SOLID)
            run.pixel(x,base + (fallback ? (code == SOLID ? 2 : 0) : 1));
        if (code >= 0)
            run.glyphs.add(new Glyph(((x-1)<<12)+(code&4095),3,(char)(base+24+(code>>12))));
    }

    void emit(LayoutRow[] rows) {
        // Resolve from front to back, then write from back to front. Preserve the
        // undercoat before the partial foreground at a shared color boundary.
        paint.curve(() -> cells.forEach(this::place), () ->
                runs.entrySet().stream().sorted(Comparator.comparingInt(e -> e.getKey().layer))
                        .forEach(e -> e.getValue().write(rows[e.getKey().row],e.getKey().color)));
    }

    static Component offset(int dx) {
        var text = new StringBuilder();
        Run.move(text,dx);
        return Component.translatable(KEY,"",Component.text(text.toString())).font(FONT);
    }

    private static final class Run {
        final List<Glyph> glyphs = new ArrayList<>();
        int first;
        int end;
        int base;

        void pixel(int x, int value) {
            if (x != end || value != base) {
                flush();
                first = x;
                base = value;
            }
            end = x+1;
        }

        void flush() {
            while (first < end) {
                int n = end-first;
                int width = Math.min(128,Integer.highestOneBit(n));
                int shift = Integer.numberOfTrailingZeros(width);
                glyphs.add(new Glyph(first<<12,Math.max(2,width)+1,(char)(base+3*shift)));
                first += width;
                // An opaque tail may overlap its neighbor to avoid three or more shorter spans.
                if (n<2*width && Integer.bitCount(n)>2) first = end-width;
            }
        }

        void write(LayoutRow row, int color) {
            flush();
            int peak = 0;
            for (var g : glyphs) peak = Math.max(peak,g.x+(g.advance<<12)-CENTER);
            // All characters are three UTF-8 bytes. Grouping by fractional part can save
            // space moves on long arcs, spatial order can skip them on adjacent spans.
            String spatial = encode(Comparator.comparingInt(Glyph::x));
            String fractional = encode(Comparator.comparingInt(g -> g.x&63));
            String text = spatial.length() <= fractional.length() ? spatial : fractional;
            var value = Component.translatable(KEY,"",Component.text(text)).font(FONT).color(TextColor.color(color));
            int quarters = (peak+1023)>>10;
            row.kind = "Curve";
            row.put(0,value,0,quarters,-quarters);
        }

        String encode(Comparator<Glyph> order) {
            glyphs.sort(order);
            var text = new StringBuilder();
            int cursor = CENTER;
            for (var g : glyphs) {
                move(text,g.x-cursor);
                text.append(g.value);
                cursor = g.x+(g.advance<<12);
            }
            move(text,CENTER-cursor);
            return text.toString();
        }

        static void move(StringBuilder text, int dx) {
            if ((dx>>12)!=0) text.append((char)(0xf720+(dx>>12)));
            if ((dx&4032)!=0) text.append((char)(0xf850+((dx>>6)&63)));
            if ((dx&63)!=0) text.append((char)(0xf890+(dx&63)));
        }
    }
}
