package fixture.inprocess;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.command.CmdConfirm;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.mockbukkit.mockbukkit.exception.UnimplementedOperationException;

/** Fixture command in the 7.0 style: {@code /kitfixture greet}. */
@CmdExecutor(alias = {"kitfixture"}, description = "In-process fixture command")
public class GreetCommand extends BaseCommandExecutor {
    @Autowired
    private GreetingService greetingService;

    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @CmdMapping(format = "greet")
    public void greet(@CmdSender Player player) {
        greetingService.greet(player);
    }

    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    @CmdMapping(format = "unsupported")
    public void unsupported() {
        throw new UnimplementedOperationException("fixture command body");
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

    @CmdConfirm
    @CmdMapping(format = "reset")
    public void reset(@CmdSender CommandSender sender) {
        sender.sendMessage("Greetings reset");
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("/kitfixture greet");
    }
}
