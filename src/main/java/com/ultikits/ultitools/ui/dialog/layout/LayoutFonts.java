package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.layout.DrawCommand;
import com.ultikits.ultitools.ui.layout.FontSize;
import com.ultikits.ultitools.ui.layout.Rect;
import com.ultikits.ultitools.ui.layout.TextMeasure;
import static com.ultikits.ultitools.ui.dialog.layout.LayoutSprites.*;
import java.util.*;
import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.ApiStatus;

@ApiStatus.Internal
public final class LayoutFonts implements TextMeasure {
    public static final LayoutFonts INSTANCE = new LayoutFonts();

    public static final TextMeasure.Curves CURVES = new TextMeasure.Curves() {
        @Override public int width(List<DrawCommand.Run> line, FontSize size) { return INSTANCE.width(line, size); }
        @Override public Cursor cursor(FontSize size) { return INSTANCE.cursor(size); }
    };

    // Overprint the whole bold span a quarter pixel to the right, regardless of color or font changes.
    static final int BOLD_OFFSET4 = 1;
    private final byte[] widths = asset("widths.bin");

    // Vertical ink bounds relative to the client row, in quarter pixels, before provider shift.
    // FreeType at 4x with the pack's size-dependent baseline, rounded outwards below.
    // Plane 0 uses the vanilla bitmap envelope. Planes 4..7 are main, 8..9 extra.
    private static final int[] TOP4 = {-12,0,0,0,-2,-4,-8,-10,0,-4};
    private static final int[] BOTTOM4 = {36,0,0,0,35,38,40,43,32,36};

    @ApiStatus.Internal public record Run(String text, Key font, int advance4, int residualY) {}

    private LayoutFonts() {}

    /** Whether the panel fonts can measure and draw the text, at any size. */
    public static boolean drawable(String text) {
        try {
            text.codePoints().forEach(LayoutFonts::skip);
            return true;
        } catch (Unmeasurable unsupported) {
            return false;
        }
    }

    @ApiStatus.Internal
    public static final class Unmeasurable extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;
    }

    @Override public Cursor cursor(FontSize size) {
        return new Cursor() {
            private int advance;
            private boolean previousBold;

            @Override public void add(int codePoint, boolean bold) {
                int cp = drawn(codePoint);
                if (skip(cp)) return;
                int plane = plane(cp, size.pixels() - 3);
                int width = advance4(displayCodePoint(cp, plane), plane, size);
                advance = Math.addExact(advance, width + (bold && !previousBold ? BOLD_OFFSET4 : 0));
                previousBold = bold;
            }

            @Override public int width(boolean ellipsis, boolean bold) {
                int extra = 0;
                if (ellipsis) {
                    int plane = plane('…', size.pixels() - 3);
                    extra = advance4(displayCodePoint('…', plane), plane, size) + (bold && !previousBold ? BOLD_OFFSET4 : 0);
                }
                return Math.ceilDiv(Math.addExact(advance, extra), 4);
            }
        };
    }

    private int advance4(int cp, int plane, FontSize size) {
        return switch (plane) {
            case 0 -> 4 * Math.abs(widths[cp]);
            case 9 -> 4 * size.pixels();
            default -> widths[plane * 65536 + cp];
        };
    }

    @Override public int width(List<DrawCommand.Run> line, FontSize size) {
        var cursor = cursor(size);
        for (var part : line) {
            String text = part.text();
            for (int i = 0; i < text.length();) {
                int cp = text.codePointAt(i);
                i += Character.charCount(cp);
                cursor.add(cp, part.bold());
            }
        }
        return cursor.width(false, false);
    }

    public int width(String line, FontSize size, boolean bold) {
        return Math.ceilDiv(runs(line,size,bold,0).stream().mapToInt(Run::advance4).sum(),4);
    }

    /** dy is the signed distance from the nearest line center (-4..4). */
    public List<Run> runs(String line, FontSize size, boolean bold, int dy) {
        if (dy < -4 || dy > 4) throw new IllegalArgumentException("dy");
        var result = new ArrayList<Run>();
        var text = new StringBuilder();
        int current = -1;
        int advance = 0;
        for (int i=0; i<line.length();) {
            int cp = drawn(line.codePointAt(i));
            i += Character.charCount(cp);
            if (skip(cp)) continue;
            int plane = plane(cp, size.pixels()-3);
            cp = displayCodePoint(cp, plane);
            int width = advance4(cp, plane, size);
            if (plane != current && !text.isEmpty()) {
                result.add(run(text, current, advance, dy));
                text.setLength(0);
                advance = 0;
            }
            current = plane;
            text.appendCodePoint(cp);
            advance = Math.addExact(advance,width);
        }
        if (!text.isEmpty()) result.add(run(text,current,advance + (bold ? BOLD_OFFSET4 : 0),dy));
        return result;
    }

    /** The panel font has no no-break space, and the one of the client is up to three times as wide as a space. */
    private static int drawn(int cp) { return cp == 0xa0 ? ' ' : cp; }

    private static boolean skip(int cp) {
        if (Character.isISOControl(cp) || cp == 0xa7 || cp == 0xfe0e || cp == 0xfe0f) return true;
        int type = Character.getType(cp);
        int dir = Character.getDirectionality(cp);
        if (dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT || dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
                || type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                || type == Character.COMBINING_SPACING_MARK || cp == 0x200d || cp == 0x200c) throw new Unmeasurable();
        return type == Character.FORMAT || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR;
    }

    private int plane(int cp, int main) {
        if (cp >= 65536) return 0;
        if (widths[main*65536+cp] != 0) return main;
        if (widths[8*65536+cp] == 0) return 0;
        return main == 7 ? 9 : 8;
    }

    private int displayCodePoint(int cp, int plane) {
        if (plane != 0) return cp;
        return Character.getType(cp) == Character.PRIVATE_USE || cp >= 0x40000 || widths[cp] == 0 ? 0x25a1 : cp;
    }

    Rect inkBounds(DrawCommand.Line line, int width, int rowY, int dy) {
        int top = Integer.MAX_VALUE;
        int bottom = Integer.MIN_VALUE;
        for (var part : line.runs()) {
            String text = part.text();
            for (int i=0; i<text.length();) {
                int cp = drawn(text.codePointAt(i));
                i += Character.charCount(cp);
                if (skip(cp)) continue;
                int plane = plane(cp,line.size().pixels()-3);
                int y = rowY + shift(plane,dy);
                top = Math.min(top,y + Math.floorDiv(TOP4[plane],4));
                bottom = Math.max(bottom,y + Math.ceilDiv(BOTTOM4[plane],4));
            }
        }
        if (top>bottom) return new Rect(line.x(),rowY,0,0);
        // Ink can overhang either side by up to 3/4 px. Width includes bold overprint.
        int left = Math.max(0,line.x()-1);
        return new Rect(left,top,line.x()+width+1-left,bottom-top);
    }

    private static int shift(int plane, int dy) {
        return switch (plane) { case 0 -> 0; case 8 -> dy/2*2; case 9 -> Math.round(dy/3f)*3; default -> dy; };
    }

    private static Run run(StringBuilder text, int plane, int advance, int dy) {
        int shift = shift(plane,dy);
        return new Run(text.toString(),Key.key("ultitools",BASE+"t"+plane+"_"+shift),advance,dy-shift);
    }

    public static Set<String> write(Map<String,byte[]> files) {
        for (String name : List.of("OFL.txt","UNICODE.txt")) files.put(ROOT+name,asset(name));
        var compressed = new TreeSet<String>();
        for (int height : new int[]{3,7,13}) for (int i=0; i<=8; i++) {
            String name = "edges/"+i+"-"+height+".png";
            files.put(ROOT+"textures/"+name,asset(name));
        }
        for (String name : List.of("rim1.png","rim16.png")) files.put(ROOT+"textures/"+name,asset(name));
        var names = new ArrayList<>(List.of("main.ttf","extra.ttf","edges.json","rim.json"));
        for (int i=0; i<batches(); i++) for (String dy : ITEM_SHIFTS) names.add("i"+i+"_"+dy+".json");
        for (String name : names) {
            String path = ROOT+"font/"+BASE+name;
            files.put(path,asset(name+".deflate"));
            compressed.add(path);
        }
        for (int plane=4; plane<=7; plane++) ttf(files,plane,plane+3,-4,-3,-2,-1,0,1,2,3,4);
        ttf(files,8,FontSize.BODY.pixels(),-4,-2,0,2,4);
        ttf(files,9,FontSize.TITLE.pixels(),-3,0,3);
        font(files,"t0_0",List.of("space","default","unifont").stream()
                .map(id -> new TreeMap<>(Map.of("type","reference","id","minecraft:include/"+id))).toList());
        return compressed;
    }
    private static void ttf(Map<String,byte[]> files, int plane, int size, int... shifts) {
        for (int d : shifts)
            font(files,"t"+plane+"_"+d,List.of(new TreeMap<>(Map.of("type","ttf","size",size,"oversample",4,
                    "shift",List.of(0,d-3+size*0.38),"file","ultitools:"+BASE+(plane >= 8 ? "extra.ttf" : "main.ttf")))));
    }
}
