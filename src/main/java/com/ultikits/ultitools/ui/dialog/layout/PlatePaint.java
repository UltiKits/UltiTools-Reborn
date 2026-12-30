package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.layout.Style;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.Objects;

/** The body and Submit use different text anchors. Cut the same silhouette at the join. */
final class PlatePaint {
    private final LayoutRenderer renderer;
    private final Style style;
    private final Theme theme;
    private final int height;
    private final int start;
    private final int stop;
    private final int origin;
    private final LayoutRow row;

    static void submitSides(LayoutRenderer renderer, LayoutRow row, int edge, int fill) {
        for (int side : new int[]{-1,1}) {
            int x = side == -1 ? -154 : 153;
            renderer.band(row,x,x+1,-6,16,edge);
            renderer.band(row,side == -1 ? -153 : 54,side == -1 ? -54 : 153,-6,16,fill);
            x = side == -1 ? -153 : 152;
            renderer.band(row,x,x+1,10,2,edge);
            x = side == -1 ? -152 : 150;
            renderer.band(row,x,x+2,10,2,fill);
            renderer.band(row,x,x+2,12,1,edge);
        }
    }

    PlatePaint(LayoutRenderer renderer, Style style, Theme theme, int height, int start, int stop, int origin, LayoutRow row) {
        this.renderer = renderer;
        this.style = style;
        this.theme = theme;
        this.height = height;
        this.start = start;
        this.stop = stop;
        this.origin = origin;
        this.row = row;
    }

    private int exclude;
    void sides(int half) {
        exclude = half;
        paint();
    }

    void paint() {
        if (style.shadow()) layer(style.shadowOffsetX(),style.shadowOffsetY(),0,style.shadowColor(),0);
        int border = Math.min(style.borderWidth(),height/2);
        if (border > 0) layer(0,0,0,Objects.requireNonNullElse(style.border(),theme.border()),border);
        layer(0,0,border,Objects.requireNonNullElse(style.fill(),theme.background()),-1);
    }

    private void layer(int dx, int dy, int inset, int color, int cover) {
        int end = Math.min(stop,height-inset+dy);
        for (int y=Math.max(start,inset+dy); y<end;) {
            int left = left(y-dy,inset)+dx;
            int right = right(y-dy,inset)+dx;
            int next = y+1;
            while (next<end && next!=Math.max(7,cover) && next!=height-Math.max(7,cover) && left==left(next-dy,inset)+dx && right==right(next-dy,inset)+dx) next++;
            // The next opaque layer covers the middle. Only paint the exposed sides.
            int cut = Math.max(7,cover);
            if (cover >= 0 && y >= cut && next <= height-cut) {
                strip(Math.max(-155,left),-154+cover,y-origin,next-origin,color);
                strip(154-cover,Math.min(155,right),y-origin,next-origin,color);
            } else {
                strip(Math.max(-155,left),Math.min(155,right),y-origin,next-origin,color);
            }
            y = next;
        }
    }

    private int left(int y, int inset) {
        return -154+inset+pad(style.topLeftRadius(),y,inset)+pad(style.bottomLeftRadius(),height-1-y,inset);
    }

    private int right(int y, int inset) {
        return 154-inset-pad(style.topRightRadius(),y,inset)-pad(style.bottomRightRadius(),height-1-y,inset);
    }

    private int pad(int radius, int y, int inset) {
        return LayoutPaint.pad(Math.max(0,Math.min(height/2,radius)-inset),y-inset);
    }

    private void strip(int left, int right, int top, int bottom, int color) {
        if (exclude > 0 && left < exclude && right > -exclude) {
            if (left < -exclude) strip(left,-exclude,top,bottom,color);
            if (right > exclude) strip(exclude,right,top,bottom,color);
            return;
        }
        // A tall form has only two body rows. Keep the last strip inside the
        // signed ascent range by overlapping the previous strip in the same run.
        for (int y=top; y<bottom;) {
            if (bottom > 162 && bottom-y <= 16) {
                renderer.band(row,left,right,bottom-16,16,color);
                break;
            }
            int h = Integer.highestOneBit(Math.min(16,bottom-y));
            renderer.band(row,left,right,y,h,color);
            y += h;
        }
    }
}
