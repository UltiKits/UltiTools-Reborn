package fixture.commands;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.bukkit.entity.Player;

import com.ultikits.ultitools.command.ConfiguredCommands;
import com.ultikits.ultitools.scheduling.Scheduler;

/** Author code that is the same in a module and in an ordinary plugin: both only need their Scheduler. */
public class Rewards {
    private final Scheduler scheduler;

    public Rewards(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    public CompletableFuture<ConfiguredCommands.Report> give(Player player, List<String> configured) {
        return ConfiguredCommands.of(configured).with("player", player.getName()).runAsConsole(scheduler);
    }

    public CompletableFuture<ConfiguredCommands.Report> runAs(Player player, List<String> configured) {
        return ConfiguredCommands.of(configured).with("player", player.getName()).runAsPlayer(scheduler, player);
    }
}
