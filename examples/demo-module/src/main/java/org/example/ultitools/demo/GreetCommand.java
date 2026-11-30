package org.example.ultitools.demo;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;

@CmdExecutor(alias = "ultidemo", description = "Send and record a greeting")
@CmdTarget(CmdTarget.CmdTargetType.PLAYER)
public final class GreetCommand extends BaseCommandExecutor {
    @Autowired
    private GreetingService greetings;

    @CmdMapping(format = "greet <recipient>")
    public void greet(@CmdSender Player player, @CmdParam("recipient") String recipient) {
        greetings.recordGreeting(recipient);
        greetings.greet(player, recipient);
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        greetings.showHelp(sender);
    }
}
