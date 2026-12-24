package fixture.splitlayout;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.ComponentScan;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.Transactional;
import org.bukkit.plugin.Plugin;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import fixture.sibling.SiblingService;
import fixture.siblingscan.NestedSiblingService;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

@UltiToolsModule(scanBasePackages = "fixture.splitlayout", scanBasePackageClasses = SiblingService.class,
        additionalEntities = fixture.splitdata.OutsideVisit.DeclaredVisit.class)
public class SplitLayoutModule extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }

    @Configuration
    @ComponentScan(basePackageClasses = NestedSiblingService.class)
    public static class Startup {
        @Autowired public Writes writes;
        @Autowired public Plugin owner;
    }

    @Service
    public static class Writes {
        @Transactional
        public void insertThenFail(UltiToolsPlugin module, Visit visit) {
            module.getDataOperator(Visit.class).insert(visit);
            throw new IllegalStateException("after insert");
        }
    }

    @Service
    public static class GreetingService {
        @Autowired public Clock clock;
    }

    @Configuration
    public static class OwnClock {
        @Bean
        public Clock clock() {
            return Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        }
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
