package com.ultikits.ultitools.ui.dialog.layout;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import javax.imageio.ImageIO;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ControlSkinTest {
    // Three masks per half per radius. All nontransparent widths are measured just like
    // BitmapProvider, including the small cutouts on the left.
    private static int alpha(int n, int x, int y) {
        int depth = Math.min(y, 19-y);
        if (n < 54) {
            if (x >= 9) return 0;
            int radius = n/6;
            int side = n%2 == 0 ? x : 8-x;
            int pad = LayoutPaint.pad(radius, depth);
            boolean edge = depth == 0 || side == pad || side < LayoutPaint.pad(radius, depth-1);
            return switch (n%6 / 2) {
                case 0 -> side >= pad && !edge ? 38 : 0;
                case 1 -> side >= pad && edge ? 205 : 0;
                default -> side < pad ? 255 : 0;
            };
        }
        if (n < 56) {
            if (x >= 110) return 0;
            boolean rail = depth >= 7 && x > 0 && x < 109;
            return n == 54 ? (rail ? 0 : 255) : (rail ? 48 : 0);
        }
        if (n < 60) {
            int side = n%2 == 0 ? x : 138-x;
            int pad = LayoutPaint.pad(4,depth);
            if (n < 58) return side < pad ? 255 : 0;
            return side < pad ? 0 : depth == 0 || side == 0 ? 225 : 255;
        }
        if (n >= 67) return (y == 1 || y == 18) && x == (n == 67 ? 1 : 137) ? 255 : 0;
        if (n >= 62) return x >= 88 ? 0 : n == 62 ? (depth == 0 ? 0 : 38) : (depth == 0 ? 205 : 0);
        int radius = n == 60 ? 7 : 5;
        int dx = Math.max(0, Math.abs(x-16)-(n == 60 ? 9 : 0));
        return dx*dx+(y-10)*(y-10) <= radius*radius ? 255 : 0;
    }


    private record Sheet(String name, int width, int height, int[] tiles) {}
    private static final Sheet[] SHEETS = {
        new Sheet("caps",9,133,java.util.stream.IntStream.range(0,54).toArray()),
        new Sheet("masks",110,133,new int[]{54,55,62,63}),
        new Sheet("faces",139,20,new int[]{56,57,58,59,60,61,67,68})
    };

    public static void main(String[] args) throws Exception {
        for (var sheet : SHEETS) generate(sheet);
    }

    private static void generate(Sheet sheet) throws Exception {
        // 170 × 225 / 255 = 150 over the black rim. White hover adds 30.
        boolean faces = sheet.name.equals("faces");
        byte[] gray = {-1,-1,-1,faces ? (byte)170 : -1,-1,-1};
        byte[] opacity = {0,38,48,(byte)(faces ? 225 : 150),(byte)205,-1};
        var palette = new IndexColorModel(4,6,gray,gray,gray,opacity);
        var image = new BufferedImage(sheet.width*sheet.tiles.length,sheet.height,BufferedImage.TYPE_BYTE_BINARY,palette);
        for (int i=0; i<sheet.tiles.length; i++) for (int y=0; y<20; y++) for (int x=0; x<sheet.width; x++) {
            int a = alpha(sheet.tiles[i],x,y);
            int index = 0;
            while ((opacity[index]&255) != a) index++;
            image.getRaster().setSample(i*sheet.width+x,y,0,index);
        }
        ImageIO.write(image,"png",Path.of("src/main/dialog-assets/control-"+sheet.name+".png").toFile());
    }

    @Test void packagedMasksMatchTheRadiusAndRailGeometry() throws Exception {
        for (var sheet : SHEETS) {
            var image = ImageIO.read(getClass().getResource("/dialog-assets/control-"+sheet.name+".png"));
            for (int i=0; i<sheet.tiles.length; i++) for (int y=0; y<sheet.height; y++) for (int x=0; x<sheet.width; x++)
                assertEquals(y < 20 ? alpha(sheet.tiles[i],x,y) : 0,image.getRGB(i*sheet.width+x,y)>>>24);
        }
    }
}
