package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.dialog.panel.PanelTheme;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.*;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.jetbrains.annotations.ApiStatus;

/** Native labels start six pixels below a button's top. A text field has a separate caption.
 * A slider value changes width, so the next fixed label carries masks for the whole run. */
@ApiStatus.Internal
public final class ControlSkin {
    private static final Map<Integer,List<Integer>> OFFSETS = Map.of(
            20,List.of(30,36,60,66,90,96,126),
            38,List.of(48,54,78,84,114),
            56,List.of(66,72,102,132));
    private static final String FONT = LayoutSprites.BASE + "fc";
    private final LayoutRow row = new LayoutRow(LayoutSprites.INSTANCE, 0, false);
    private final Theme theme;

    static int valueBackground(Theme theme) {
        // The client supplies white digits independently of the caption color.
        int background = pigment(theme.text());
        return PanelTheme.contrast(0xffffff, background) >= 4.5 ? background : 0x243651;
    }

    public ControlSkin(Theme theme) { this.theme = theme; }

    static void write(Map<String,byte[]> files, Map<String,String> lang) {
        // Each ascent decodes its own atlas. Keep the nine-pixel corners separate
        // from the two shared straight strips and the single-ascent button faces.
        sheet(files,"faces");
        var chars = new StringBuilder();
        for (int n=0; n<69; n++) {
            String code = Character.toString(0xe000+n);
            chars.append(code);
            lang.put("u2c"+n,code);
        }
        // Caption or button, plus 30 pixels for each intervening slider that still fits.
        OFFSETS.forEach((height,offsets) -> fields(files,chars,height,offsets));
        LayoutSprites.font(files,"fc6",List.of(provider("faces",20,6,chars.substring(56,62)+chars.substring(67))));
    }

    // Walk back from Submit. Normally a fixed caption carries all preceding slider masks.
    // If the next mask is out of range, make the intervening slider another fixed anchor.
    public static BitSet anchors(FormPage<?> root) {
        var fields = root.form().inputs();
        var anchors = new BitSet();
        int next = fields.size();
        for (int i=next-1; i>=0; i--) {
            var field = fields.get(i);
            if (field instanceof TextInput || field instanceof SliderInput) {
                int height = field instanceof TextInput t ? FormPage.boxHeight(t.maxLines()) : 20;
                boolean caption = next<fields.size() && fields.get(next) instanceof TextInput;
                if (!OFFSETS.get(height).contains(30*(next-i)+(caption ? 0 : 6)+height-20)) {
                    next = i+1;
                    anchors.set(next);
                }
            }
            if (!(field instanceof SliderInput)) next = i;
        }
        return anchors;
    }

    /** The widget that colors this text field or slider: the next one with a fixed label, or Submit after the last field. */
    public static int painter(FormPage<?> root, int index) {
        var fields = root.form().inputs();
        var anchors = anchors(root);
        int next = index+1;
        while (next<fields.size() && fields.get(next) instanceof SliderInput && !anchors.get(next)) next++;
        return next;
    }

    private static String sheet(Map<String,byte[]> files,String name) {
        files.put(LayoutSprites.ROOT+"textures/"+FONT+name+".png",LayoutSprites.asset("control-"+name+".png"));
        return name;
    }

    private static String font(int height,int delta) {
        return height == 20 ? "fc"+delta : "fc"+height+"_"+delta;
    }

    private static void fields(Map<String,byte[]> files,StringBuilder chars,int height,List<Integer> offsets) {
        String strips = height == 20 ? chars.substring(54,56)+chars.substring(62,64) : chars.substring(62,67);
        for (int delta : offsets) {
            // Transparent padding only up to the required ascent. Reuse the original tallest sheet.
            String suffix = delta == 126 ? "" : height+"_"+delta;
            int cell = 7+delta;
            String caps = suffix.isEmpty() ? chars.substring(0,54) : chars.substring(0,4)+chars.substring(6,54);
            LayoutSprites.font(files,font(height,delta),List.of(
                    provider(sheet(files,"caps"+suffix),cell,delta,caps),
                    provider(sheet(files,"masks"+suffix),cell,delta,strips)));
        }
    }

    private static Map<String,Object> provider(String sheet,int height,int delta,String chars) {
        return new TreeMap<>(Map.of("type","bitmap","file","ultitools:"+FONT+sheet+".png",
                "height",height,"ascent",7+delta,"chars",List.of(chars)));
    }

    // These two exact grays identify the client's input text and shadow.
    static int pigment(int rgb) {
        return rgb == 0xe0e0e0 || rgb == 0x383838 ? rgb+1 : rgb;
    }

    private void mask(int n, int delta, int x, int width, int color) {
        mask(n,delta,x,width,color,20);
    }

    private void mask(int n, int delta, int x, int width, int color, int height) {
        var tile = new LayoutSprites.Tile(Key.key("ultitools",LayoutSprites.BASE+font(height,delta)),"u2c"+n,(width+1)*4,width,delta == 6 ? 20 : 7+delta);
        row.paint(x*4,tile,TextColor.color(n >= 67 ? color : pigment(color)));
    }

    static boolean countOverlapsValue(FormPage<?> page, int slider) {
        return slider>0 && page.width(slider)==110 && page.width(slider-1)>=194
                && page.form().inputs().get(slider-1) instanceof com.ultikits.ultitools.ui.TextInput text
                && text.maxLines()>1;
    }

    public void previousText(int delta, int center, FormPage<?> page, int index, int height) {
        int width = page.width(index);
        int left = center-width/2;
        // Three passes of the existing 205/255 border leave under 1% of the native rim.
        int passes = page.border(index,-1)<0 && !page.sheet() ? 1 : 3;
        textCorners(delta, page, index, height, width, left, passes);
        int strip = height == 20 ? 88 : 22;
        for (int x=left+9; x<left+width-9; x+=strip) {
            if (!page.sheet()) mask(62,delta,x,strip,page.background(index,theme.accent()),height);
            for (int pass=0; pass<passes; pass++) mask(63,delta,x,strip,page.border(index,theme.border()),height);
        }
        // The native character count starts four pixels below the box. The next
        // widget covers it after ten pixels, but a caption needs the full fourteen.
        if (height > 20) {
            for (int x=left+width-88; x<left+width; x+=strip)
                mask(64,delta,x,strip,theme.background(),height);
            coverNextControl(delta, center, page, index, height, width, left, strip);
        }
    }

    private void textCorners(int delta, FormPage<?> page, int index, int height, int width, int left, int passes) {
        int radius = page.radius(index);
        int cut = LayoutPaint.pad(radius,0);
        for (int i=0; i<2; i++) {
            int x = left+(width-9)*i;
            int n = radius*6+i;
            if (!page.sheet()) mask(n,delta,x,9-i,page.background(index,theme.accent()),height);
            for (int pass=0; pass<passes; pass++) mask(n+2,delta,x,9,page.border(index,theme.border()),height);
            if (radius > 0) mask(n+4,delta,x,cut == 0 ? 0 : i == 0 ? cut : 9,theme.background(),height);
        }
    }

    private void coverNextControl(int delta, int center, FormPage<?> page, int index, int height,
                                  int width, int left, int strip) {
        // A narrower slider leaves part of the count exposed beside its right edge.
        var fields = page.form().inputs();
        if (index+1 < fields.size() && width >= 280 && (fields.get(index+1) instanceof com.ultikits.ultitools.ui.ToggleInput
                || fields.get(index+1) instanceof com.ultikits.ultitools.ui.ChoiceInput<?>))
            mask(66,delta,center+139,8,theme.background(),height);
        if (index+1 < fields.size() && fields.get(index+1) instanceof com.ultikits.ultitools.ui.SliderInput) {
            int start = center+page.width(index+1)/2;
            int end = left+width;
            if (end-start == 8) mask(66,delta,start,8,theme.background(),height);
            else for (int x=start; x<end; x+=strip)
                mask(65,delta,Math.min(x,end-strip),strip,theme.background(),height);
            // The last four rows of the count overlap the next widget. Restore
            // the whole top of the separate value box, even for partial overlap.
            if (countOverlapsValue(page,index+1)) {
                boolean anchor = anchors(page).get(index+1);
                int right = center+(anchor ? 148 : 134);
                for (int x=center+(anchor ? 56 : 78); x<right; x+=strip)
                    mask(65,delta,Math.min(x,right-strip),strip,valueBackground(theme),height);
            }
        }
    }

    public void previousSlider(int delta, int center, int track, int width) {
        if (width != 110) {
            // The filled track has no open interior to match, so its strips also cover the two side columns.
            int edge = width == FormPage.FILLED_TRACK ? 0 : 1;
            for (int x=center-width/2+edge; x<center+width/2-edge; x+=88)
                mask(62,delta,x,88,track);
            return;
        }
        mask(54,delta,center-55,110,theme.background());
        mask(55,delta,center-55,109,track);
    }

    public void face() {
        for (int i=0; i<2; i++) {
            int x = i*139-139;
            mask(56+i,6,x,i == 0 ? LayoutPaint.pad(4,0) : 139,theme.background());
            mask(58+i,6,x,139,theme.surface());
            // The inset corner is over the native fill. Match the face's 150/255 tint over black.
            // The overlay computes this tint along the whole curve and hides this bitmap.
            mask(67+i,6,x,i == 0 ? 2 : 138,LayoutPaint.blend(0,pigment(theme.surface()),150,255));
        }
    }

    public void toggle(boolean on) {
        mask(60,6,98,33,on ? theme.accent() : theme.muted());
        mask(61,6,on ? 107 : 89,22,theme.surface());
    }

    public void text(int x,Component value,int width4) { row.put(x*4,value,width4); }
    public Component finish() { return row.finish(); }

    public static Component move(int pixels) {
        var result = Component.text();
        for (var tile : LayoutSprites.INSTANCE.move4(pixels*4)) result.append(LayoutRow.glyph(tile));
        return result.build();
    }
}
