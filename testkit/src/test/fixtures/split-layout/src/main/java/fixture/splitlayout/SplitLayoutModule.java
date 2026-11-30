package fixture.splitlayout;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import fixture.sibling.SiblingService;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

@UltiToolsModule(scanBasePackages = "fixture.splitlayout", scanBasePackageClasses = SiblingService.class)
public class SplitLayoutModule extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }

    @Service
    public static class GreetingService {
    }

    @CmdExecutor(alias = "splitfixture", description = "Split-layout fixture command")
    public static class GreetingCommand extends BaseCommandExecutor {
        @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
        @CmdMapping(format = "greet")
        public void greet(@CmdSender Player player) {
            player.sendMessage(Component.text("Hello from the module"));
        }

        @Override
        protected void handleHelp(CommandSender sender) {
            sender.sendMessage(Component.text("/splitfixture greet"));
        }
    }

    @EventListener
    public static class JoinListener implements Listener {
        @EventHandler
        public void onJoin(PlayerJoinEvent event) {
            event.joinMessage(Component.text("Joined the split-layout fixture"));
        }
    }

    @Table("split_layout_visits")
    public static class Visit extends BaseDataEntity<String> {
    }
}
