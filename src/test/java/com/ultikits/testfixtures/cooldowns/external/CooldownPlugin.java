package com.ultikits.testfixtures.cooldowns.external;

import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.services.Cooldowns;
import java.time.Duration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** A connected JavaPlugin written against the public API only, using the same key as the module fixture. */
public class CooldownPlugin extends JavaPlugin {
    public Mentions mentions;

    @Service
    public static class Mentions {
        private final Cooldowns cooldowns;

        public Mentions(CooldownPlugin plugin, Cooldowns cooldowns) {
            this.cooldowns = cooldowns;
            plugin.mentions = this;
        }

        public boolean mention(Player player) {
            return cooldowns.tryStart(player, "mention", Duration.ofMinutes(10));
        }
    }
}
