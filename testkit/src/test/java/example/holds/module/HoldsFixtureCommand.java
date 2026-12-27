package example.holds.module;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.services.PlayerHolds;
import com.ultikits.ultitools.services.PlayerHolds.Part;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

@CmdExecutor(alias = "testkitholdsmodule")
public class HoldsFixtureCommand extends BaseCommandExecutor {
    private final PlayerHolds holds;

    public HoldsFixtureCommand(PlayerHolds holds) {
        this.holds = holds;
    }

    @CmdMapping(format = "take <player>")
    public void take(@CmdSender CommandSender sender, @CmdParam("player") Player player) {
        holds.take(player, Part.INVENTORY, Part.EXPERIENCE);
        player.getInventory().addItem(new ItemStack(Material.STICK));
        sender.sendMessage("taken");
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("Usage: /testkitholdsmodule take <player>");
    }
}
