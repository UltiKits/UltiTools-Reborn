package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.ui.layout.Theme;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.jetbrains.annotations.ApiStatus;

/** Trial masks relative to a native button's label (six pixels below its top). */
@ApiStatus.Internal
public final class ControlSkin {
    private static final String FONT = LayoutSprites.BASE+"controls";
    private static final int CELL = 52;
    private final LayoutRow row = new LayoutRow(LayoutSprites.INSTANCE,0,false);
    private final Theme theme;

    public ControlSkin(Theme theme) { this.theme = theme; }

    static void write(Map<String,byte[]> files, Map<String,String> lang) {
        var sheet = new BufferedImage(139, CELL*20, BufferedImage.TYPE_INT_ARGB);
        var chars = new ArrayList<String>();
        for (int n=0;n<20;n++) {
            String code = Character.toString(0xe000+n);
            chars.add(code);
            lang.put("ultitools.control."+n,code);
            for (int y=0;y<20;y++) for (int x=0;x<139;x++) {
                int depth = Math.min(y,19-y);
                int side = n%2==0 ? x : 138-x;
                int pad = depth==0 ? 3 : depth==1 ? 1 : 0;
                boolean edge = depth==0 || side==pad || side<3 && depth==1;
                int alpha = switch(n/2) {
                    case 0,1 -> side<pad ? 0 : edge ? 160 : 70;
                    case 2 -> side<pad ? 255 : 0;
                    case 3 -> side<pad ? 0 : 255;
                    case 4 -> side<pad ? 0 : edge ? 150 : 255;
                    case 5,9 -> x>=128 ? 0 : n%2==0 ? (depth<7 ? 255 : 0) : (depth>=7 ? 44 : 0);
                    case 6,7 -> side<pad ? 255 : 0;
                    default -> {
                        int radius = n==16 ? 7 : 5;
                        int dx = Math.max(0, Math.abs(x-16)-(n==16?9:0));
                        yield dx*dx+(y-10)*(y-10)<=radius*radius ? 255 : 0;
                    }
                };
                int offset = switch(n/2) {
                    case 0,6,9 -> 6;
                    case 1,5,7 -> 0;
                    case 2,3,4,8 -> 30;
                    default -> throw new AssertionError();
                };
                sheet.setRGB(x,n*CELL+offset+y,alpha<<24|0xffffff);
            }
        }
        try (var bytes = new ByteArrayOutputStream()) {
            ImageIO.write(sheet,"png",bytes);
            files.put(LayoutSprites.ROOT+"textures/"+FONT+".png",bytes.toByteArray());
        } catch (IOException e) { throw new UncheckedIOException(e); }
        LayoutSprites.font(files,"controls",List.of(new TreeMap<>(Map.of("type","bitmap",
                "file","ultitools:"+FONT+".png","height",CELL,"ascent",43,"chars",chars))));
    }

    private void mask(int n,int x,int width,int color) {
        var tile = new LayoutSprites.Tile(Key.key("ultitools",FONT),"ultitools.control."+n,(width+1)*4,width,CELL);
        row.paint(x*4,tile,TextColor.color(color));
    }

    public void previousText(boolean textLabel) {
        int tint = theme.equals(Theme.DARK) ? 0x78a8ff : 0x7aabe8;
        for (int i=0;i<2;i++) {
            int x = (textLabel?0:-139)+139*i;
            mask((textLabel?0:2)+i,x,139,tint);
            mask((textLabel?12:14)+i,x,i==0?3:139,theme.background());
        }
    }

    public void previousSlider(boolean text) {
        int x = text ? 75 : -64;
        mask(text ? 18 : 10,x,128,theme.background());
        mask(text ? 19 : 11,x,128,theme.accent());
    }

    public void face(boolean hover) {
        for (int i=0;i<2;i++) {
            int x = i*139-139;
            mask(4+i,x,i==0?3:139,theme.background());
            mask((hover?8:6)+i,x,139,theme.surface());
        }
    }

    public void toggle(boolean on) {
        mask(16,98,33,on ? theme.accent() : theme.muted());
        mask(17,on ? 107 : 89,22,theme.surface());
    }

    public void text(int x,Component value,int width4) { row.put(x*4,value,width4); }

    public Component finish() { return row.finish(); }

    public static Component move(int pixels) {
        var result = Component.text();
        for (var tile : LayoutSprites.INSTANCE.move4(pixels*4)) result.append(LayoutRow.glyph(tile));
        return result.build();
    }
}
