package example.testplayer;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

@CmdExecutor(alias = "testkitplayerfixture")
public class PlayerFixtureCommand extends BaseCommandExecutor {
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @CmdMapping(format = "open")
    public void open(@CmdSender Player player) {
        player.openInventory(Bukkit.createInventory(null, 9, Component.text("Player fixture")));
    }

    @CmdMapping(format = "events")
    public void events(@CmdSender CommandSender sender) {
        PlayerFixturePlugin.EVENTS.forEach(sender::sendMessage);
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("Usage: /testkitplayerfixture open|events");
    }
}
