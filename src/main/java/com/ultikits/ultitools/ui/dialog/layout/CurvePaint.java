package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.layout.DrawCommand;
import com.ultikits.ultitools.ui.layout.DrawCommand.*;
import com.ultikits.ultitools.ui.layout.Rect;
import java.util.*;
import static com.ultikits.ultitools.ui.dialog.layout.CurveInk.*;
import static java.lang.Math.*;

/** The high byte selects a tagged glyph. Twelve exact binary fraction bits travel in X.
 * See text.fsh for the inverse. Distances are in layout pixels, positive outside. */
final class CurvePaint {
    private static final double REACH = sqrt(0.5);
    private final LayoutPaint paint;
    private final LayoutRow[] rows;
    private final int shift;
    private final boolean label;

    CurvePaint(LayoutPaint paint, LayoutRow[] rows, int shift, boolean label) {
        this.paint = paint;
        this.rows = rows;
        this.shift = shift;
        this.label = label;
    }

    static int radial(double x, double y, double outer, double inner) {
        double radius = hypot(x,y);
        if (outer<=inner || radius-outer>=REACH || inner-radius>=REACH) return CLEAR;
        boolean out = outer-radius<REACH, in = inner>0 && radius-inner<REACH;
        if (!out && !in) return SOLID;
        int side = !in ? 0 : !out ? 1 : 1+(int)(2*(outer-inner));
        int delta = (int)(round(2*(out ? outer : inner)) - round(2*radius));
        int index = (int)(2*x)+162 + 325*(((int)(2*y)+162)/2);
        return 12*index+3*side+delta+1;
    }

    private static int line(double nx, double ny, double d, boolean thin) {
        int angle = (int)round(atan2(ny,nx)*1024/TAU)&1023;
        if (thin) return 902144+(angle%512)*256+(int)round(d*(angle>=512 ? -100 : 100))+128;
        return 640000+angle*256+(int)round(d*160)+128;
    }

    private interface Coverage { double at(double dx, double dy, int scale); }

    // Only joins, caps and cells containing more than one contour need explicit samples.
    private static void samples(CurveInk ink, int x, int y, int color, Coverage coverage) {
        int slot = 0;
        for (int s=1; s<=4; s++) for (int j=0; j<s; j++) for (int i=0; i<s; i++) {
            double a = coverage.at((i+0.5)/s-0.5,(j+0.5)/s-0.5,s);
            int value = (int)round(255*clamp(a,0,1));
            if (value>0) ink.put(x,y,color,false,1033216+256*slot+value);
            slot++;
        }
    }

    private static double cover(double distance, int scale) {
        return clamp(0.5-distance*scale,0,1);
    }

    void box(Box b) {
        var r = b.rect();
        if (b.shadow()) rounded(b,b.shadowColor(),true,false,0,0);
        int stroke = b.border()==null ? 0 : min(b.borderWidth(),max(r.width(),r.height()));
        // Paint through the inner seam. A transparent fill instead cuts a real hole.
        if (stroke>0) rounded(b,b.border(),false,false,0,b.fill()==null ? stroke : 0);
        if (b.fill()!=null) rounded(b,b.fill(),false,b.gradientEnd()!=null,stroke,0);
    }

    private static int padding(int radius, int x, int inset) {
        if (x>=radius) return inset;
        double d = radius-x;
        return (int)ceil(radius-sqrt(max(0,(radius-inset)*(radius-inset)-d*d)));
    }

    private void rounded(Box b, int color, boolean shadow, boolean gradient, int inset, int hole) {
        var r = b.rect();
        int w = r.width(), h = r.height();
        int left = r.x()+(shadow ? b.shadowOffsetX() : 0);
        int top = r.y()+shift+(shadow ? b.shadowOffsetY() : 0);
        int x0 = max(0,left), y0 = max(0,top);
        int x1 = min(left+w,288), y1 = min(top+h,label ? 20 : rows.length*9);
        if (x1<=x0 || y1<=y0) return;
        var ink = new CurveInk(paint,new Rect(x0,y0,x1-x0,y1-y0),label);
        var corners = LayoutPaint.Corners.of(b,false);
        boolean columns = gradient && b.horizontalGradient();
        // Keep the straight part of a horizontal gradient as a single vertical band.
        for (int x=x0; columns && x<x1; x++) {
            int u = x-left;
            if (min(u,w-1-u)<inset) continue;
            int start = padding(u<w/2 ? corners.topLeft() : corners.topRight(),min(u,w-1-u),inset);
            int end = h-padding(u<w/2 ? corners.bottomLeft() : corners.bottomRight(),min(u,w-1-u),inset);
            paint.band(x,top+start,1,end-start,LayoutPaint.blend(color,b.gradientEnd(),u,max(1,w-1)),true);
        }
        // Solid interiors use the same movable tiles as square boxes. Coalesce
        // identical horizontal spans before splitting into power-of-two tiles.
        boolean bands = !label && !columns && hole==0;
        int start = y0, from = 0, to = 0, shade = 0;
        for (int y=y0; bands && y<=y1; y++) {
            int v = y-top, c = min(v,h-1-v);
            int a = v<h/2 ? corners.topLeft() : corners.bottomLeft();
            int bRight = v<h/2 ? corners.topRight() : corners.bottomRight();
            int l = c<inset ? x0 : max(x0,left+padding(a,c,inset));
            int rEdge = c<inset ? x0 : min(x1,left+w-padding(bRight,c,inset));
            int tint = gradient && y<y1 ? LayoutPaint.blend(color,b.gradientEnd(),v,max(1,h-1)) : color;
            if (y==y1 || l!=from || rEdge!=to || shade!=tint) {
                paint.band(from,start,to-from,y-start,shade,!shadow);
                from = l;
                to = rEdge;
                shade = tint;
                start = y;
            }
        }
        for (int y=y0; y<y1; y++) for (int x=x0; x<x1; x++) {
            int u = x-left, v = y-top;
            int a = min(u,w-1-u), c = min(v,h-1-v);
            int radius = v<h/2 ? (u<w/2 ? corners.topLeft() : corners.topRight())
                    : (u<w/2 ? corners.bottomLeft() : corners.bottomRight());
            if (columns && c>=padding(radius,a,inset) || bands && a>=padding(radius,c,inset)) continue;
            int edge = min(a,c);
            if (edge<inset) continue;
            int code = hole==0 || edge<hole ? SOLID : CLEAR;
            boolean old = code==SOLID;
            if (a<radius && c<radius) {
                double dx = (a+0.5-radius)*(u<w/2 ? 1 : -1);
                double dy = (c+0.5-radius)*(v<h/2 ? 1 : -1);
                double inner = hole>0 ? max(0,radius-hole) : 0;
                code = radial(dx,dy,radius-inset,inner);
                double d = hypot(dx,dy);
                old = d<radius-inset && d>=inner;
            }
            int tint = !gradient ? color : b.horizontalGradient()
                    ? LayoutPaint.blend(color,b.gradientEnd(),u,max(1,w-1))
                    : LayoutPaint.blend(color,b.gradientEnd(),v,max(1,h-1));
            ink.put(x-x0,y-y0,tint,old,code);
        }
        ink.emit(rows);
    }

    int shape(Curve c, List<DrawCommand> later) {
        var r = c.rect();
        var ink = new CurveInk(paint,new Rect(r.x(),r.y()+shift,r.width(),r.height()),label);
        int consumed = 0;
        if (!c.points().isEmpty()) path(c,ink);
        else {
            var colors = new int[360];
            consumed = slices(c,later,colors);
            var style = c.style();
            int stroke = style.border()==null ? 0 : min(style.borderWidth(),r.width());
            boolean opening = style.fill()==null && (c.hole()==0 ? 2 : 4)*stroke<r.width()-c.hole();
            if (stroke>0) arc(c,ink,style.border(),0,opening ? stroke : 0,null);
            if (style.fill()!=null) arc(c,ink,style.fill(),stroke,0,consumed==0 ? null : colors);
        }
        ink.emit(rows);
        return consumed;
    }

    // Recognize a complete partition in any paint order. Independent overlapping arcs
    // retain normal source-over order. Chart and custom stacks use the same path.
    private static int slices(Curve first, List<DrawCommand> later, int[] colors) {
        if (first.sweep()==360) return 0;
        Arrays.fill(colors,-1);
        int degrees = 0;
        for (int i=0; i<=later.size(); i++) {
            if (!((i==0 ? first : later.get(i-1)) instanceof Curve c) || !c.points().isEmpty()
                    || !c.rect().equals(first.rect()) || c.hole()!=first.hole() || c.style().fill()==null
                    || c.style().border()!=null && c.style().borderWidth()>0) break;
            for (int k=0; k<c.sweep(); k++) {
                int j = (c.start()+k)%360;
                if (colors[j]!=-1) return 0;
                colors[j] = c.style().fill();
            }
            degrees += c.sweep();
            if (degrees==360) return i;
        }
        return 0;
    }

    private static double bearing(double x, double y) {
        return x==0 && y==0 ? 0 : (toDegrees(atan2(x,-y))+360)%360;
    }

    private static double wedge(Curve c, double x, double y) {
        if (c.sweep()==360) return -1000;
        double a = (bearing(x,y)+360-c.start())%360;
        double delta = a<c.sweep() ? -min(a,c.sweep()-a) : min(a-c.sweep(),360-a);
        return hypot(x,y)*sin(toRadians(clamp(delta,-90,90)));
    }

    private static double alpha(Curve c, double x, double y, int inset, int s) {
        double outer = c.rect().width()/2.0-inset;
        double inner = c.hole()==0 ? 0 : c.hole()/2.0+inset;
        if (outer<=inner) return 0;
        double r = hypot(x,y);
        double a = cover(r-outer,s)-(inner==0 ? 0 : cover(r-inner,s));
        return a*cover(wedge(c,x,y)+inset,s);
    }

    private void arc(Curve c, CurveInk ink, int color, int inset, int cut, int[] colors) {
        int w = c.rect().width();
        double outer = w/2.0-inset, inner = c.hole()==0 ? 0 : c.hole()/2.0+inset;
        for (int y=0; y<w; y++) for (int x=0; x<w; x++) {
            double u = x+0.5-w/2.0, v = y+0.5-w/2.0;
            int code = radial(u,v,outer,inner);
            if (code==CLEAR) continue;
            double r = hypot(u,v);
            boolean old = r<outer && r>=inner;
            if (colors!=null) {
                slice(ink,x,y,u,v,colors,outer,inner,old,code);
                continue;
            }
            double d = wedge(c,u,v);
            if (d+inset>=REACH) continue;
            if (c.sweep()!=360) old &= (bearing(u,v)+360-c.start())%360<c.sweep() && d<=-inset;
            if (cut>0) {
                double gap = max(r-outer,inner==0 ? -1000 : inner-r);
                old &= max(gap,d)>-cut || r>=outer-cut;
                if (max(gap,d)+cut<=-REACH) continue;
                if (max(gap,d)+cut<REACH && d+cut<=-REACH && code==SOLID) {
                    // Reverse the relevant radial edge of the inset opening.
                    code = r-outer>=inner-r || inner==0 ? radial(u,v,outer,outer-cut)
                            : radial(u,v,inner+cut,inner);
                } else if (max(gap,d)+cut<REACH) code = CLEAR;
            }
            if (code==SOLID && d+inset > -REACH && (cut==0 || d+cut>=REACH)) {
                // Away from the hub and the other ray, this cell is a single half-plane.
                double a = toRadians(c.start()), b = toRadians(c.start()+c.sweep());
                double first = -u*cos(a)-v*sin(a), last = u*cos(b)+v*sin(b);
                if (abs(first-d)<1e-8 && abs(last-d)>2*REACH) {
                    ink.put(x,y,color,old,line(-cos(a),-sin(a),d+inset,false));
                    continue;
                }
                if (abs(last-d)<1e-8 && abs(first-d)>2*REACH) {
                    ink.put(x,y,color,old,line(cos(b),sin(b),d+inset,false));
                    continue;
                }
            }
            if (d+inset > -REACH || code==CLEAR) {
                paint.spend(30,0);
                samples(ink,x,y,color,(dx,dy,s) -> alpha(c,u+dx,v+dy,inset,s)
                        -(cut==0 ? 0 : alpha(c,u+dx,v+dy,cut,s)));
                code = CLEAR;
            }
            ink.put(x,y,color,old,code);
        }
    }

    private void slice(CurveInk ink, int x, int y, double u, double v, int[] colors,
                              double outer, double inner, boolean old, int code) {
        double r = hypot(u,v), a = bearing(u,v);
        int owner = colors[(int)a%360], boundary = -1;
        int span = r<=REACH ? 180 : (int)ceil(toDegrees(asin(REACH/r)));
        for (int i=(int)a-span+1; i<=(int)a+span; i++) {
            int j = (i+360)%360;
            if (colors[(j+359)%360]==colors[j]) continue;
            if (boundary>=0) { boundary = -2; break; }
            boundary = j;
        }
        if (boundary==-1) {
            ink.put(x,y,owner,old,code);
            return;
        }
        if (boundary>=0 && code==SOLID) {
            double nx = cos(toRadians(boundary)), ny = sin(toRadians(boundary));
            int before = colors[(boundary+359)%360], after = colors[boundary];
            double d = u*nx+v*ny;
            if (abs(d)>=REACH) {
                ink.put(x,y,owner,old,SOLID);
                return;
            }
            ink.put(x,y,before,old && owner==before,SOLID);
            ink.put(x,y,after,old && owner==after,line(-nx,-ny,-d,false),1);
            return;
        }
        // At the hub or rim assign subpixel areas, then invert source-over so their
        // combined coverage is exactly the radial mask, including at narrow slices.
        if (old) ink.put(x,y,owner,true,CLEAR);
        int slot = 0;
        paint.spend(480,0);
        var counts = new TreeMap<Integer,Integer>();
        for (int s=1; s<=4; s++) for (int j=0; j<s; j++) for (int i=0; i<s; i++) {
            double px = u+(i+0.5)/s-0.5, py = v+(j+0.5)/s-0.5;
            double radius = hypot(px,py);
            double total = cover(radius-outer,s)-(inner==0 ? 0 : cover(radius-inner,s));
            counts.clear();
            for (int p=0; p<4; p++) for (int q=0; q<4; q++) {
                double angle = bearing(px+(p-1.5)/(4*s),py+(q-1.5)/(4*s));
                counts.merge(colors[(int)angle%360],1,Integer::sum);
            }
            double remaining = 1;
            for (var e : counts.descendingMap().entrySet()) {
                double weight = e.getValue()*total/16;
                int value = (int)round(255*weight/remaining);
                if (value>0) ink.put(x,y,e.getKey(),false,1033216+256*slot+value,2+e.getKey());
                remaining -= weight;
            }
            slot++;
        }
    }

    private record Segment(double x, double y, double dx, double dy, double length) {
        double along(double u, double v) { return (u-x)*dx+(v-y)*dy; }
        double distance(double u, double v) {
            double t = clamp(along(u,v),0,length);
            return hypot(u-x-t*dx,v-y-t*dy);
        }
    }

    private void path(Curve c, CurveInk ink) {
        int color = c.style().fill();
        double radius = c.thickness()/2.0, offset = c.thickness()%2==0 ? 0.5 : 0;
        // A bucket contains only segments whose expanded projection reaches it.
        int w = c.rect().width(), h = c.rect().height(), stride = (w+3)/4;
        var bins = new ArrayList<List<Segment>>(Collections.nCopies(stride*((h+3)/4),null));
        double pad = radius+REACH;
        paint.spend(c.points().size(),0);
        for (int i=1; i<c.points().size(); i++) {
            var a = c.points().get(i-1);
            var b = c.points().get(i);
            if (i>=2 && b.equals(c.points().get(i-2))) continue; // Retraced arrow arm.
            double dx = b.x()-a.x(), dy = b.y()-a.y(), len = hypot(dx,dy);
            var segment = new Segment(a.x()+offset,a.y()+offset,dx/max(1,len),dy/max(1,len),len);
            int first = max(0,(int)(min(a.y(),b.y())+offset-pad)/4);
            int last = min((h-1)/4,(int)(max(a.y(),b.y())+offset+pad)/4);
            for (int j=first; j<=last; j++) {
                double start = dy==0 ? 0 : clamp((4*j-pad-segment.y)/dy,0,1);
                double end = dy==0 ? 1 : clamp((4*j+3+pad-segment.y)/dy,0,1);
                double x0 = segment.x+start*dx, x1 = segment.x+end*dx;
                int left = max(0,(int)(min(x0,x1)-pad)/4);
                int right = min(stride-1,(int)(max(x0,x1)+pad)/4);
                paint.spend(16*(right-left+1),0);
                for (int k=j*stride+left; k<=j*stride+right; k++) {
                    if (bins.get(k)==null) bins.set(k,new ArrayList<>());
                    bins.get(k).add(segment);
                }
            }
        }
        for (int y=0; y<c.rect().height(); y++) for (int x=0; x<c.rect().width(); x++) {
            var segments = bins.get(y/4*stride+x/4);
            if (segments==null) continue;
            Segment nearest = null;
            double min = radius+REACH;
            int count = 0;
            for (var segment : segments) {
                double d = segment.distance(x,y);
                if (d<radius+REACH) count++;
                if (d<min) { nearest = segment; min = d; }
            }
            if (nearest==null) continue;
            double along = nearest.along(x,y);
            int code = CLEAR;
            if (min<=radius-REACH) code = SOLID;
            else if (count==1 && along>=REACH && along<=nearest.length-REACH) {
                double nx = -nearest.dy, ny = nearest.dx;
                double d = (x-nearest.x)*nx+(y-nearest.y)*ny;
                if (radius==0.5) code = line(nx,ny,d,true);
                else code = d<0 ? line(-nx,-ny,-d-radius,false) : line(nx,ny,d-radius,false);
            } else {
                paint.spend(30*segments.size(),0);
                int u=x, v=y;
                samples(ink,x,y,color,(dx,dy,s) -> {
                    double distance = Double.MAX_VALUE;
                    for (var segment : segments) distance = min(distance,segment.distance(u+dx,v+dy));
                    return cover(distance-radius,s);
                });
            }
            ink.put(x,y,color,min<=radius,code);
        }
    }
}
