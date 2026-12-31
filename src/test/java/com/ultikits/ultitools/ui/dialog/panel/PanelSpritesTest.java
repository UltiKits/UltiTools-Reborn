package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.util.*;
import net.kyori.adventure.text.object.SpriteObjectContents;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class PanelSpritesTest {
    @Test void everyItemResolvesToAnAtlasEntry() throws Exception {
        var sprites = new Properties();
        try (var in = getClass().getResourceAsStream("/panel-sprites.properties")) { sprites.load(in); }
        boolean start = !MockBukkit.isMocked();
        if (start) MockBukkit.mock();
        try {
            var missing = new ArrayList<String>();
            int checked = 0;
            int custom = 0;
            for (Material material : Material.values()) {
                if (material.isLegacy() || material == Material.AIR || !material.isItem()) continue;
                checked++;
                var name = material.name().toLowerCase(Locale.ROOT);
                if (!(PanelLayout.sprite(name) instanceof SpriteObjectContents icon)) {
                    missing.add(name);
                    continue;
                }
                if (material != Material.BARRIER) assertNotEquals("item/barrier",icon.sprite().value(),name);
                String[] path = icon.sprite().value().split("/");
                var large = LayoutSprites.INSTANCE.item16(name,4);
                if (large.isEmpty()) {
                    missing.add(name);
                } else if (large.get().font().value().startsWith("l"+PanelPack.VERSION+"/g")) {
                    custom++;
                } else {
                    assertEquals(LayoutSprites.INSTANCE.item16(path[1],4),large,name);
                }
                assertEquals("minecraft:"+path[0]+"s",icon.atlas().asString(),name);
                assertEquals("minecraft",icon.sprite().namespace());
                assertEquals(path[0],sprites.getProperty(path[1]),name);
            }
            assertEquals(1657,checked);
            assertEquals(0,missing.size(),missing::toString);
            assertEquals(90,custom);
        } finally {
            if (start) MockBukkitHelper.safeUnmock();
        }
    }
}
