package com.ultikits.ultitools.ui.dialog.layout;

import java.util.*;
import net.kyori.adventure.text.*;
import net.kyori.adventure.text.format.*;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites.Tile;

/** All horizontal distances are quarter pixels, including intermediate moves. */
final class LayoutRow {
    private final LayoutSprites sprites;
    private final TextComponent.Builder row = Component.text().shadowColor(ShadowColor.none()).decoration(TextDecoration.BOLD,false);
    private final int origin;
    private final int width;
    private final boolean header;
    private int cursor;
    private int peak;
    private float replay;
    String kind = "Hit";
    private final List<String> kinds = new ArrayList<>();

    private void append(Component value) {
        row.append(value);
        kinds.add(kind);
    }

    // Measure a single child in the real wrapper, then add the other JSON values and commas.
    long account(Map<String,Long> totals, Map<Component,Integer> sizes) {
        var built = row.build();
        var children = built.children();
        long bytes = LayoutRenderer.bytes(built.children(List.of(children.getFirst())));
        for (int i=0; i<children.size(); i++) {
            long size = sizes.computeIfAbsent(children.get(i), LayoutRenderer::bytes);
            totals.merge(kinds.get(i),size,Long::sum);
            if (i>0) bytes += size+1;
        }
        return bytes;
    }

    LayoutRow(LayoutSprites sprites, int start, boolean header) {
        this.sprites = sprites;
        this.header = header;
        width = header ? 272*4 : start*8;
        origin = start*4;
        move(origin);
    }

    static Component glyph(Tile tile) {
        return Component.translatable(tile.translationKey(), "").font(tile.font());
    }

    private void step(int dx) {
        cursor = Math.addExact(cursor, dx);
        peak = Math.max(cursor, peak);
        replay += dx / 4f;
        if (replay*4 != cursor || !header && cursor > 292*4)
            throw new LayoutRenderer.Failure("prefix","Layout prefix overflow at " + cursor);
    }

    private void move(int dx) {
        int expected = cursor + dx;
        if (dx != 0) for (Tile tile : sprites.move4(dx)) {
            append(glyph(tile));
            step(tile.advance4());
        }
        if (cursor != expected) throw new LayoutRenderer.Failure("drift","Layout move drift");
    }

    void paint(int offset, Tile tile, TextColor color) {
        kind = "Box";
        move(origin+offset-cursor);
        append(glyph(tile).color(color));
        step(tile.advance4());
    }

    void put(int offset, Component glyph, int advance, int... steps) {
        move(origin+offset-cursor);
        append(glyph);
        if (steps.length == 0) step(advance);
        else for (int dx : steps) step(dx);
        move(-offset-advance);
        if (cursor != origin) throw new LayoutRenderer.Failure("run","Unbalanced layout run");
    }

    static void verify(LayoutRow... rows) {
        int measured = 0;
        int peak = 0;
        for (var r : rows) {
            measured = Math.max(measured, r.cursor);
            peak = Math.max(peak, r.peak);
        }
        if (peak > measured || measured > 292*4) throw new LayoutRenderer.Failure("reflow","Layout reflow");
    }

    Component finish() {
        kind = "spacing";
        move(width-cursor);
        if (cursor != width) throw new LayoutRenderer.Failure("row","Unbalanced layout row");
        return row.build();
    }
}
