package com.ultikits.testfixtures.cooldowns.module;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.services.Cooldowns;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.bukkit.entity.Player;

/** A module written against the public API only, with an injected cooldown on a chat mention. */
@UltiToolsModule
public class CooldownModule extends UltiToolsPlugin {
    public CooldownModule(Path folder) {
        super("CooldownModule", "1.0.0", List.of(), List.of(), 0, CooldownModule.class.getName(), folder.toString());
    }

    @Override
    public boolean registerSelf() {
        return true;
    }

    public Mentions mentions() {
        return getContext().getBean(Mentions.class);
    }

    @Service
    public static class Mentions {
        @Autowired private Cooldowns cooldowns;

        public boolean mention(Player player) {
            return cooldowns.tryStart(player, "mention", Duration.ofMinutes(10));
        }

        public Duration remaining(Player player) {
            return cooldowns.remaining(player, "mention");
        }
    }
}
