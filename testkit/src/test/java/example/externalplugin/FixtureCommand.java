package example.externalplugin;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import org.bukkit.command.CommandSender;

@CmdExecutor(alias = "testkitexternalfixture")
public class FixtureCommand extends BaseCommandExecutor {
    @CmdMapping(format = "hello")
    public void hello(@CmdSender CommandSender sender) {
        sender.sendMessage("Hello from the external plugin fixture!");
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("Usage: /testkitexternalfixture hello");
    }
}
