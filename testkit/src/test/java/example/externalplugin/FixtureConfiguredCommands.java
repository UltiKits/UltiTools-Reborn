package example.externalplugin;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.command.ConfiguredCommands;
import com.ultikits.ultitools.scheduling.Scheduler;
import java.util.List;
import java.util.stream.Collectors;
import org.bukkit.command.CommandSender;

/** Runs a fixed list the way configured commands run and prints the report when asked. */
@CmdExecutor(alias = "testkitconfiguredcommands")
public class FixtureConfiguredCommands extends BaseCommandExecutor {
    private static final List<String> CONFIGURED = List.of(
            "/say reward for {player}",
            "testkitmissingcommand {player}",
            "minecraft:give {player} minecraft:not_an_item",
            "testkitbrokencommand {player}",
            "minecraft:give {player} minecraft:stone",
            "say last {player}");

    private final Scheduler scheduler;
    private String last = "pending";

    public FixtureConfiguredCommands(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    @CmdMapping(format = "run <player>")
    public void run(@CmdSender CommandSender sender, @CmdParam("player") String player) {
        last = "pending";
        ConfiguredCommands.of(CONFIGURED).with("player", player).runAsConsole(scheduler)
                .thenAccept(report -> last = "accepted=" + report.accepted().size() + " notRun=" + report.notRun()
                        .stream().map(entry -> entry.reason() + ":" + entry.command() + " - " + entry.message())
                        .collect(Collectors.joining("; ")));
        sender.sendMessage(last);
    }

    @CmdMapping(format = "report")
    public void report(@CmdSender CommandSender sender) {
        sender.sendMessage(last);
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("Usage: /testkitconfiguredcommands run <player>|report");
    }
}
