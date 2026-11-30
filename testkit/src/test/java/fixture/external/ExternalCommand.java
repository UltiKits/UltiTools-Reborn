package fixture.external;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;

@CmdExecutor(alias = {"kitexternal"}, description = "External plugin fixture command")
public class ExternalCommand extends BaseCommandExecutor {
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @CmdMapping(format = "greet")
    public void greet(@CmdSender Player player) {
        player.sendMessage("Hello from the external plugin");
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("/kitexternal greet");
    }
}
