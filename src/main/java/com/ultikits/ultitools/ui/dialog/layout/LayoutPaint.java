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
    private final boolean nativeLabel;
    private final int[][] ceiling = new int[CONTENT_HEIGHT+1][CONTENT_WIDTH+1];
    private final BitSet opaque = new BitSet((CONTENT_WIDTH+1)*(CONTENT_HEIGHT+1));
    private final List<Ink> ink = new ArrayList<>();
    private final List<Runnable> layers = new ArrayList<>();
    private final List<Runnable> output = new ArrayList<>();
    private final List<Runnable> items = new ArrayList<>();

    // Deterministic limits on the additional work before retrying the ordinary packed page.
    private boolean scaledMotion;
    private int work = 500_000;
    private int bytes = 262144;

    void spend(int operations, int encoded) {
        work -= operations;
        bytes -= encoded;
        if (work<0 || bytes<0) throw new LayoutRenderer.Failure("curve","Curve budget exceeded");
    }

    private record Ink(Rect bounds, int row) {}

    LayoutPaint(LayoutRow[] rows, LayoutSprites sprites, int shift) {
        this(rows,sprites,shift,false);
    }

    LayoutPaint(LayoutRow[] rows, LayoutSprites sprites, int shift, boolean nativeLabel) {
        this.nativeLabel = nativeLabel;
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

    void motion(Rect bounds, int row, Runnable draw) {
        scaledMotion = true;
        foreground(bounds,row,draw);
        layers.add(() -> {
            if (!nativeLabel && latest(bounds)<row)
                throw new LayoutRenderer.Failure("curve","Scaled animation crosses foreground rows");
        });
    }

    void curve(Runnable place, Runnable draw) {
        layers.add(() -> {
            place.run();
            output.add(draw);
        });
    }

    // Like place(), but keep long horizontal runs in the compact font. Resolve each
    // cell separately so a label over one corner never moves an unrelated edge.
    int curveRow(int x, int y) {
        if (nativeLabel) return 0;
        int row = y/9;
        spend(1+ink.size(),0);
        for (var earlier : ink) {
            var b = earlier.bounds;
            if (earlier.row>row && x>=b.x() && x<b.x()+b.width() && y>=b.y() && y<b.y()+b.height())
                row = earlier.row;
        }
        return ceiling[y][x] = Math.min(row,ceiling[y][x]);
    }

    void box(Box box) {
        var r = box.rect();
        if (r.width()==0 || r.height()==0) return;
        if (box.shadow()) round(box, box.shadowColor(), true, false);
        if (box.fill()!=null) round(box, box.fill(), false, false);
        if (box.border()!=null && box.borderWidth()>0
                && (box.gradientEnd()!=null || !box.border().equals(box.fill()))) {
            round(box, box.border(), false, true);
        }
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

    // Both paint and occlusion use the same pixel mask. Transpose for a left-to-right gradient.
    record Corners(int topLeft, int topRight, int bottomRight, int bottomLeft) {
        static Corners of(Box b, boolean transpose) {
            int max = Math.min(b.rect().width(), b.rect().height()) / 2;
            int tr = Math.min(max, b.topRightRadius());
            int bl = Math.min(max, b.bottomLeftRadius());
            return new Corners(Math.min(max, b.topLeftRadius()), transpose ? bl : tr,
                    Math.min(max, b.bottomRightRadius()), transpose ? tr : bl);
        }

        int left(int y, int h) { return pad(topLeft,y) + pad(bottomLeft,h-1-y); }
        int right(int y, int h) { return pad(topRight,y) + pad(bottomRight,h-1-y); }
    }

    static boolean covers(Box b, Rect r) {
        var box = b.rect();
        int top = r.y()-box.y();
        int bottom = top+r.height()-1;
        int h = box.height();
        if (top<0 || bottom>=h || bottom<top) return false;
        var c = Corners.of(b,false);
        int left = r.x()-box.x();
        int right = box.width()-left-r.width();
        return left>=0 && right>=0 && opaque(c.topLeft,left,top) && opaque(c.topRight,right,top)
                && opaque(c.bottomLeft,left,h-1-bottom) && opaque(c.bottomRight,right,h-1-bottom);
    }

    // Test the farthest corner of the cell. Center coverage may be partial at GUI scale > 1.
    private static boolean opaque(int radius, int x, int y) {
        return x>=radius || y>=radius || Math.hypot(radius-x,radius-y)<=radius;
    }

    static int blend(int from, int to, int index, int last) {
        int color = 0;
        for (int shift=0; shift<=16; shift+=8) {
            int a = (from >> shift) & 255;
            int b = (to >> shift) & 255;
            color |= ((a*(last-index) + b*index + last/2) / last) << shift;
        }
        return color;
    }

    // The two ends of a scan line, with an optional unpainted interval between them.
    private record Span(int start, int end, int gapStart, int gapEnd, int tint) {}

    private static Span span(Corners c, int w, int h, int i, int stroke, int tint, Integer gradientEnd) {
        int left = c.left(i,h);
        int right = w-c.right(i,h);
        if (stroke>0 && i>=stroke && i<h-stroke && stroke<w) {
            // Bridge vertical steps in the outline, including those wider than the stroke.
            int a = Math.max(left+stroke, Math.max(c.left(i-stroke,h), c.left(i+stroke,h)));
            int b = Math.min(right-stroke, w-Math.max(c.right(i-stroke,h), c.right(i+stroke,h)));
            if (a<b) {
                if (gradientEnd==null) return new Span(left,right,a,b,tint);
                // A gradient only needs the hole inside the border. Keep interpolation relative
                // to the original box so changing the stroke never shifts the colors.
                return new Span(a,b,b,b,blend(tint,gradientEnd,i,h-1));
            }
        }
        if (gradientEnd!=null) {
            if (stroke>0) return new Span(0,0,0,0,0);
            if (h>1) return new Span(left,right,right,right,blend(tint,gradientEnd,i,h-1));
        }
        return new Span(left,right,right,right,tint);
    }

    private void round(Box box, int tint, boolean shadow, boolean outline) {
        var rect = box.rect();
        Integer endColor = shadow || outline ? null : box.gradientEnd();
        boolean transpose = endColor!=null && box.horizontalGradient();
        var corners = Corners.of(box,transpose);
        int w = transpose ? rect.height() : rect.width();
        int h = transpose ? rect.width() : rect.height();
        int x = rect.x() + (shadow ? box.shadowOffsetX() : 0);
        int y = rect.y() + shift + (shadow ? box.shadowOffsetY() : 0);
        int stroke = outline || endColor!=null && box.border()!=null ? box.borderWidth() : 0;
        paintBands(corners, stroke, tint, endColor, new Rect(x, y, w, h), transpose, shadow);
    }

    private void paintSpan(Span line, int x, int y, int start, int i, boolean transpose, boolean shadow) {
        if (transpose) {
            band(x+start,y+line.start,i-start,line.end-line.start,line.tint,true);
        } else {
            band(x+line.start,y+start,line.gapStart-line.start,i-start,line.tint,!shadow);
            if (line.gapEnd<line.end) band(x+line.gapEnd,y+start,line.end-line.gapEnd,i-start,line.tint,true);
        }
    }

    private void paintBands(Corners corners, int stroke, int tint, Integer endColor,
                            Rect area, boolean transpose, boolean shadow) {
        int w = area.width();
        int h = area.height();
        // Coalesce scan lines with identical spans. A radius-three button needs just three fill bands.
        int start = 0;
        Span line = span(corners,w,h,0,stroke,tint,endColor);
        for (int i=1; i<=h; i++) {
            Span next = i==h ? null : span(corners,w,h,i,stroke,tint,endColor);
            if (line.equals(next)) continue;
            paintSpan(line, area.x(), area.y(), start, i, transpose, shadow);
            line = next;
            start = i;
        }
    }

    // Only shadows can extend outside the page. Preserve the one-pixel right and bottom overhang.
    void band(int x,int y,int width,int height,int tint,boolean covers) {
        if (!covers) {
            int right = Math.min(x+width,CONTENT_WIDTH+1);
            int bottom = Math.min(y+height,Math.min(CONTENT_HEIGHT,rows.length*9)+1);
            int left = Math.max(0,x);
            int top = Math.max(0,y);
            tileBand(left,top,right-left,bottom-top,tint,false);
        } else {
            tileBand(x,y,width,height,tint,true);
        }
    }

    private void tileBand(int x, int y, int width, int height, int tint, boolean covers) {
        if (width<=0 || height<=0) return;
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

    void place(Rect r,int tint) {
        if (hidden(r)) return;
        int first = earliest(r);
        int last = Math.min(rows.length-1,latest(r));
        int row = Math.min(last,Math.max(first,r.y()/9));
        int dy = r.y()-(nativeLabel ? 6 : 9*row);
        int w = r.width();
        int h = r.height();
        boolean conflict = first>last || dy < -9;
        boolean shifted = dy<0 || dy>=9;
        if (conflict || shifted && Math.max(w,h)>16) {
            if (split(r, tint, conflict)) return;
        }
        // Only one negative offset band exists. A tall animation anchored at
        // its bottom can otherwise push a later shape into a missing font.
        if (scaledMotion && dy < -9)
            throw new LayoutRenderer.Failure("curve","Layer too far above animation anchor");
        mark(r,row);
        var tile = shifted ? sprites.under(w,h,dy) :
                sprites.tile((dy+h<7 ? "paint/" : "solid/")+w+"x"+h,dy);
        output.add(() -> rows[row].paint((r.x()-144)*4,tile,TextColor.color(tint)));
    }

    private boolean split(Rect r, int tint, boolean conflict) {
        int w = r.width();
        int h = r.height();
        if (h>1 && (h>16 || conflict)) {
            place(new Rect(r.x(),r.y(),w,h/2),tint);
            place(new Rect(r.x(),r.y()+h/2,w,h/2),tint);
            return true;
        }
        if (w>1) {
            place(new Rect(r.x(),r.y(),w/2,h),tint);
            place(new Rect(r.x()+w/2,r.y(),w/2,h),tint);
            return true;
        }
        return false;
    }

    private int earliest(Rect r) {
        int first = 0;
        for (var earlier : ink) if (intersects(earlier.bounds,r)) first = Math.max(first,earlier.row);
        return first;
    }
}
