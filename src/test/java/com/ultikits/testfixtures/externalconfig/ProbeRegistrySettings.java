package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.RemovedKey;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Sound;
import org.bukkit.block.BlockFace;
import org.bukkit.potion.PotionEffectType;

/** Settings a third-party author declares with public API only; used by both a module and an external plugin. */
@ConfigEntity("registry.yml")
@RemovedKey(path = "messages.prefix", now = "messages/<locale>.yml")
public class ProbeRegistrySettings extends AbstractConfigEntity {
    @ConfigEntry(path = "sound.open") public Sound open = Sound.BLOCK_CHEST_OPEN;
    @ConfigEntry public List<PotionEffectType> effects = new ArrayList<>(List.of(PotionEffectType.SPEED));
    @ConfigEntry public BlockFace face = BlockFace.NORTH;
    @ConfigEntry public int count = 1;

    public ProbeRegistrySettings() { super("registry.yml"); }
}
