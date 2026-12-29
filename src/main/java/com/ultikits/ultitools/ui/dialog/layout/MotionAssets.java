package com.ultikits.ultitools.ui.dialog.layout;

import java.util.StringJoiner;
import net.kyori.adventure.key.Key;
import org.jetbrains.annotations.ApiStatus;
import static com.ultikits.ultitools.ui.dialog.layout.LayoutSprites.*;
import static java.nio.charset.StandardCharsets.UTF_8;

@ApiStatus.Internal
final class MotionAssets {
    private MotionAssets() {}

    static void register(LayoutSprites sprites) {
        indicator(sprites, "motion/spinner");
        indicator(sprites, "motion/scaled/spinner");
        for (int i = 0; i < 5; i++) indicator(sprites, "motion/scaled/bar" + i);
        for (int i = 0; i < 8; i++) indicator(sprites, "motion/bar" + i);
        for (int i = 0; i <= 8; i++) {
            String name = "item/" + BASE + "fade" + i;
            sprites.addFile(ROOT + "textures/" + name + ".png", asset("motion/fade" + i + ".png"));
            sprites.addFile(ROOT + "models/" + name + ".json", """
                    {"gui_light":"front","textures":{"w":"ultitools:%1$s","particle":"ultitools:%1$s"},
                    "elements":[{"from":[0,0,8],"to":[16,16,8],"shade":false,
                    "faces":{"south":{"tintindex":0,"texture":"#w","uv":[0,0,16,16]}}}]}
                    """.formatted(name).getBytes(UTF_8));
        }
        for (int rows = 1; rows <= 18; rows++) {
            sprites.addFile(ROOT + "items/" + BASE + "veil" + rows + ".json", veil(rows));
        }
    }

    private static void indicator(LayoutSprites sprites, String id) {
        String root = ROOT + "textures/gui/sprites/" + BASE;
        for (String key : new String[]{id, id + "/static"}) {
            sprites.registerObject(key, new ObjectTile(Key.key("minecraft:gui"), Key.key("ultitools", BASE + key), 32));
            sprites.addFile(root + key + ".png", asset(key + ".png"));
        }
        sprites.addFile(root + id + ".png.mcmeta", "{\"animation\":{\"frametime\":1}}".getBytes(UTF_8));
    }

    // A 1px item follows the body. Row-major matrix offsets and scales are in sixteenths of a GUI item.
    private static byte[] veil(int rows) {
        var entries = new StringJoiner(",");
        for (int i = 0; i <= 8; i++) {
            entries.add("""
                    {"threshold":%s,"model":{"type":"minecraft:model","model":"ultitools:item/%sfade%s",
                    "tints":[{"type":"minecraft:dye","default":16777215}],
                    "transformation":[18,0,0,-8.9375,0,%s,0,1.875,0,0,1,0,0,0,0,1]}}
                    """.formatted(i == 0 ? 0 : .75 + (i - .5) / 32, BASE, i, rows * 9 / 16.0));
        }
        return """
                {"oversized_in_gui":true,"model":{"type":"minecraft:range_dispatch",
                "property":"minecraft:cooldown","entries":[%s]}}
                """.formatted(entries).getBytes(UTF_8);
    }
}
