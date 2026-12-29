package com.ultikits.ultitools.ui.dialog.layout;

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
    private static final String FONT = LayoutSprites.BASE + "fc";
    private static final int CELL = 133;
    private final LayoutRow row = new LayoutRow(LayoutSprites.INSTANCE, 0, false);
    private final Theme theme;

    public ControlSkin(Theme theme) { this.theme = theme; }

    static void write(Map<String,byte[]> files, Map<String,String> lang) {
        // Each ascent decodes its own atlas. Keep the nine-pixel corners separate
        // from the two shared straight strips and the single-ascent button faces.
        for (String sheet : List.of("caps","masks","faces"))
            files.put(LayoutSprites.ROOT+"textures/"+FONT+sheet+".png",LayoutSprites.asset("control-"+sheet+".png"));
        var chars = new StringBuilder();
        for (int n=0; n<64; n++) {
            String code = Character.toString(0xe000+n);
            chars.append(code);
            lang.put("u2c"+n,code);
        }
        for (int delta : new int[]{30,36,60,66,90,96,126})
            LayoutSprites.font(files,"fc"+delta,List.of(
                    provider("caps",CELL,delta,chars.substring(0,54)),
                    provider("masks",CELL,delta,chars.substring(54,56)+chars.substring(62))));
        LayoutSprites.font(files,"fc6",List.of(provider("faces",20,6,chars.substring(56,62))));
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
        if (width == 0) return;
        var tile = new LayoutSprites.Tile(Key.key("ultitools",FONT+delta),"u2c"+n,(width+1)*4,width,CELL);
        row.paint(x*4,tile,TextColor.color(pigment(color)));
    }

    public void previousText(int delta, int center, FormPage<?> page, int index) {
        int width = page.width(index);
        int left = center-width/2;
        // Three passes of the existing 205/255 border leave under 1% of the native rim.
        int passes = page.border(index,-1)<0 ? 1 : 3;
        int radius = page.radius(index);
        int cut = LayoutPaint.pad(radius,0);
        for (int i=0; i<2; i++) {
            int x = left+(width-9)*i;
            int n = radius*6+i;
            mask(n,delta,x,9-i,page.background(index,theme.accent()));
            for (int pass=0; pass<passes; pass++) mask(n+2,delta,x,9,page.border(index,theme.border()));
            mask(n+4,delta,x,cut == 0 ? 0 : i == 0 ? cut : 9,theme.background());
        }
        for (int x=left+9; x<left+width-9; x+=88) {
            mask(62,delta,x,88,page.background(index,theme.accent()));
            for (int pass=0; pass<passes; pass++) mask(63,delta,x,88,page.border(index,theme.border()));
        }
    }

    public void previousSlider(int delta, int center, int track, int width) {
        if (width != 110) {
            for (int x=center-width/2+1; x<center+width/2-1; x+=88)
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
