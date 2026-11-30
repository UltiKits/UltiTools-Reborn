package fixture.external;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.text.Messages;

@CmdExecutor(alias = {"kitexternal"}, description = "External plugin fixture command")
public class ExternalCommand extends BaseCommandExecutor {
    @Autowired(required = false)
    private Messages messages;

    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @CmdMapping(format = "localized")
    public void localized(@CmdSender Player player) {
        if (messages == null) {
            player.sendMessage("external.greeting");
        } else {
            messages.send(player, messages.key("external.greeting"));
        }
    }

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
