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
import com.ultikits.ultitools.text.Messages;

@CmdExecutor(alias = "ultidemo", description = "Send and record a greeting")
@CmdTarget(CmdTarget.CmdTargetType.PLAYER)
public class GreetCommand extends BaseCommandExecutor {
    @Autowired
    private GreetingActions greetings;

    @Autowired
    private Messages messages;

    @CmdMapping(format = "buy")
    public void buy(@CmdSender Player player) {
        String key = switch (NoticePurchase.buy(player)) {
            case UNAVAILABLE -> "purchase.unavailable";
            case BOUGHT -> "purchase.bought";
            case DECLINED -> "purchase.declined";
        };
        messages.send(player, messages.key(key));
    }

    @CmdMapping(format = "greet <recipient>")
    public void greet(@CmdSender Player player, @CmdParam("recipient") String recipient) {
        // This demo keeps one local SQLite write synchronous to keep the example focused on persistence.
        // For production database I/O, use @RunAsync and schedule player work back on the entity thread.
        greetings.recordGreeting(recipient);
        greetings.greet(player, recipient);
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        messages.send(sender, messages.key("greeting.help"));
    }
}
