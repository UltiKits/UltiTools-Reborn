package fixture.external;

import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.command.CmdConfirm;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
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
        messages.send(player, messages.key("external.greeting"));
    }

    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @CmdMapping(format = "greet")
    public void greet(@CmdSender Player player) {
        player.sendMessage("Hello from the external plugin");
    }

    @CmdMapping(format = "profile <name>")
    public void profile(@CmdSender CommandSender sender, @CmdParam("name") OfflinePlayer player) {
        sender.sendMessage("Matched " + player.getName());
    }

    @CmdMapping(format = "deposit <amount> [currency]")
    public void deposit(@CmdSender CommandSender sender, @CmdParam("amount") int amount,
            @CmdParam("currency") String currency) {
        sender.sendMessage("deposit " + amount + " " + currency);
    }

    @CmdMapping(format = "visit <world>")
    public void visit(@CmdSender CommandSender sender, @CmdParam(value = "world", byName = true) World world) {
        sender.sendMessage("visit " + world.getName());
    }

    @CmdConfirm(message = "kitexternalfixture:external.wipe")
    @CmdMapping(format = "wipe <name>")
    public void wipe(@CmdSender CommandSender sender, @CmdParam("name") String name) {
        sender.sendMessage("Wiped " + name);
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("/kitexternal greet");
    }
}
