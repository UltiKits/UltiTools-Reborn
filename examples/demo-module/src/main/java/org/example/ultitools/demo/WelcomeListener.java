package org.example.ultitools.demo;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.EventListener;

@EventListener
public final class WelcomeListener implements Listener {
    @Autowired
    private GreetingActions greetings;

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        var player = event.getPlayer();
        greetings.greet(player, player.getName());
    }
}
