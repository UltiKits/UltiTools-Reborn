package scripts;

import java.nio.file.*;
import javax.imageio.ImageIO;

// Launch with java .github/scripts/ScaleMotion.java from the repository root.
// Reserve three sub-cutoff texels per frame in separate sprites.
class ScaleMotion {
    public static void main(String[] args) throws Exception {
        var dir = Path.of("src/main/dialog-assets/motion");
        for (int kind = 0; kind <= 5; kind++) {
            var output = dir.resolve("scaled/" + (kind == 0 ? "spinner" : "bar" + (kind-1)));
            Files.createDirectories(output);
            for (String suffix : new String[]{".png","/static.png"}) {
                var source = dir.resolve((kind == 0 ? "spinner" : "bar0") + suffix);
                var frame = ImageIO.read(source.toFile());
                for (int y = 0; y < frame.getHeight(); y += 16) {
                    frame.setRGB(0,y,0x015dad13);
                    frame.setRGB(1,y,0x01f17e88);
                    frame.setRGB(2,y,0x01ac0000 | kind << 8 | y/16);
                }
                ImageIO.write(frame,"png",Path.of(output + suffix).toFile());
            }
        }
    }
}
