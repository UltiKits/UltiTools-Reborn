package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.layout.DrawCommand.Box;
import com.ultikits.ultitools.ui.layout.Rect;
import java.util.*;
import net.kyori.adventure.text.format.TextColor;

import static com.ultikits.ultitools.ui.Layout.*;

/** Client rows paint top to bottom. Each pixel remembers the first row that must paint over it. */
final class LayoutPaint {
    private final LayoutRow[] rows;
    private final LayoutSprites sprites;
    private final int shift;
    private final int[][] ceiling = new int[CONTENT_HEIGHT+1][CONTENT_WIDTH+1];
    private final BitSet opaque = new BitSet((CONTENT_WIDTH+1)*(CONTENT_HEIGHT+1));
    private final List<Ink> ink = new ArrayList<>();
    private final List<Runnable> layers = new ArrayList<>();
    private final List<Runnable> output = new ArrayList<>();
    private final List<Runnable> items = new ArrayList<>();

    private record Ink(Rect bounds, int row) {}

    LayoutPaint(LayoutRow[] rows, LayoutSprites sprites, int shift) {
        this.rows = rows;
        this.sprites = sprites;
        this.shift = shift;
        for (int[] line : ceiling) Arrays.fill(line,rows.length);
    }

    void foreground(Rect bounds, int row, Runnable draw) {
        foreground(bounds,row,false,draw);
    }

    void foreground(Rect bounds, int row, boolean item, Runnable draw) {
        ink.add(new Ink(bounds,row));
        layers.add(() -> {
            ink.removeLast();
            // Defer variable-width items unless a later layer touches them.
            if (item && latest(bounds)==rows.length) items.add(draw);
            else output.add(draw);
            mark(bounds,row);
        });
    }

    void box(Box box) {
        var r = box.rect();
        if (r.width()==0 || r.height()==0) return;
        if (box.shadow()) round(box,1,0x324059,false);
        if (box.fill()!=null) round(box,0,box.fill(),false);
        if (box.border()!=null && !box.border().equals(box.fill())) round(box,0,box.border(),true);
    }

    void flush() {
        for (var layer : layers.reversed()) layer.run();
        for (var draw : output.reversed()) draw.run();
        for (var draw : items.reversed()) draw.run();
    }

    static int pad(int radius,int edge) {
        if (edge>=radius) return 0;
        double d = radius-edge-0.5;
        return radius-(int)Math.round(Math.sqrt(radius*radius-d*d));
    }

    // Coalesce scan lines with identical spans. A radius-three button needs only three fill bands.
    private void round(Box box, int delta, int tint, boolean outline) {
        var rect = box.rect();
        int x = rect.x()+delta;
        int y = rect.y()+shift+delta;
        int w = rect.width();
        int h = rect.height();
        int radius = Math.min(box.radius(),Math.min(w,h)/2);
        // Bridge steps wider than one pixel on the first and last scan lines of a band.
        if (outline) for (int edge=1; edge<radius; edge++) {
            int inset = pad(radius,edge);
            int gap = pad(radius,edge-1)-inset-1;
            if (gap<=0) continue;
            for (int top : new int[]{y+edge,y+h-1-edge}) {
                band(x+inset+1,top,gap,1,tint);
                band(x+w-inset-gap-1,top,gap,1,tint);
            }
        }
        for (int i=0; i<h;) {
            int inset = pad(radius,Math.min(i,h-1-i));
            boolean sides = outline && i>0 && i<h-1;
            int end = i+1;
            while (end<h && (!outline || sides && end<h-1) && pad(radius,Math.min(end,h-1-end))==inset) end++;
            if (sides) {
                band(x+inset,y+i,1,end-i,tint);
                band(x+w-1-inset,y+i,1,end-i,tint);
            } else band(x+inset,y+i,w-2*inset,end-i,tint,delta==0);
            i=end;
        }
    }

    // Opaque equal-color tiles can overlap at the right and bottom edges.
    private void band(int x,int y,int width,int height,int tint) {
        band(x,y,width,height,tint,true);
    }

    private void band(int x,int y,int width,int height,int tint,boolean covers) {
        // Only shadows extend into the margin. Keep that strip independent of row zero.
        if (height>1 && y+height>CONTENT_HEIGHT) {
            band(x,y,width,height-1,tint,covers);
            band(x,y+height-1,width,1,tint,covers);
            return;
        }
        int w = Math.min(128,Integer.highestOneBit(width));
        int h = Math.min(128,Integer.highestOneBit(height));
        for (int top=y; top<y+height; top+=h) {
            for (int left=x; left<x+width; left+=w) {
                var r = new Rect(Math.min(left,x+width-w),Math.min(top,y+height-h),w,h);
                layers.add(() -> {
                    place(r,tint);
                    if (covers) for (int i=r.y(); i<r.y()+h; i++) {
                        int start = i*(CONTENT_WIDTH+1)+r.x();
                        opaque.set(start,start+w);
                    }
                });
            }
        }
    }

    private void mark(Rect r,int row) {
        for (int y=Math.max(0,r.y()); y<Math.min(ceiling.length,r.y()+r.height()); y++) {
            int[] line = ceiling[y];
            for (int x=r.x(); x<Math.min(line.length,r.x()+r.width()); x++) line[x]=Math.min(line[x],row);
        }
    }

    private int latest(Rect r) {
        int limit = rows.length;
        for (int y=Math.max(0,r.y()); y<Math.min(ceiling.length,r.y()+r.height()); y++)
            for (int x=r.x(); x<r.x()+r.width(); x++) limit=Math.min(limit,ceiling[y][x]);
        return limit;
    }

    private static boolean intersects(Rect a, Rect b) {
        return a.x()<b.x()+b.width() && b.x()<a.x()+a.width()
                && a.y()<b.y()+b.height() && b.y()<a.y()+a.height();
    }

    // Only exact fill and stroke spans contribute. Shadows and foreground masks can have holes.
    private boolean hidden(Rect r) {
        for (int y=r.y(); y<r.y()+r.height(); y++) {
            int start = y*(CONTENT_WIDTH+1)+r.x();
            if (opaque.nextClearBit(start)<start+r.width()) return false;
        }
        return true;
    }

    private void place(Rect r,int tint) {
        if (hidden(r)) return;
        int first = 0;
        for (var earlier : ink) if (intersects(earlier.bounds,r)) first = Math.max(first,earlier.row);
        int last = Math.min(rows.length-1,latest(r));
        int row = Math.min(last,Math.max(first,r.y()/9));
        int dy = r.y()-9*row;
        int w = r.width();
        int h = r.height();
        boolean conflict = first>last || dy < -9;
        boolean shifted = dy<0 || dy>=9;
        if (conflict || shifted && Math.max(w,h)>16) {
            if (h>1 && (h>16 || conflict)) {
                place(new Rect(r.x(),r.y(),w,h/2),tint);
                place(new Rect(r.x(),r.y()+h/2,w,h/2),tint);
                return;
            }
            if (w>1) {
                place(new Rect(r.x(),r.y(),w/2,h),tint);
                place(new Rect(r.x()+w/2,r.y(),w/2,h),tint);
                return;
            }
        }
        mark(r,row);
        var tile = shifted ? sprites.under(w,h,dy) :
                sprites.tile((dy+h<7 ? "paint/" : "solid/")+w+"x"+h,dy);
        output.add(() -> rows[row].paint((r.x()-144)*4,tile,TextColor.color(tint)));
    }
}
