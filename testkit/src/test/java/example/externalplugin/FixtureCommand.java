package example.externalplugin;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import org.bukkit.World;
import org.bukkit.command.CommandSender;

@CmdExecutor(alias = "testkitexternalfixture")
public class FixtureCommand extends BaseCommandExecutor {
    @CmdMapping(format = "hello")
    public void hello(@CmdSender CommandSender sender) {
        sender.sendMessage("Hello from the external plugin fixture!");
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

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("Usage: /testkitexternalfixture hello");
    }
}
