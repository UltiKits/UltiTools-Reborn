package fixture.splitexternal.features;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.annotations.ModuleEventHandler;
import com.ultikits.ultitools.annotations.PlayerCache;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.events.ModuleEvent;
import com.ultikits.ultitools.text.Messages;
import fixture.splitexternal.SplitExternalPlugin;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.plugin.java.JavaPlugin;

@Service
public class Activity {
    public final JavaPlugin owner;
    public final SplitExternalPlugin main;
    @PlayerCache public final Set<UUID> players = new HashSet<>();
    @Autowired public Messages messages;
    @Autowired public Greeting greeting;
    @Autowired public Recovery recovery;
    @Autowired public Clock clock;
    public int ticks;

    public Activity(JavaPlugin owner, SplitExternalPlugin main) {
        this.owner = owner;
        this.main = main;
        main.setActivity(this);
    }

    @Scheduled(delay = 1, period = 1)
    public void tick() {
        ticks++;
    }

    @ModuleEventHandler
    public void ping(Ping event) {
        event.deliveries++;
    }

    public static class Ping extends ModuleEvent {
        public int deliveries;
    }

    public record Greeting(String text) {}

    @Configuration
    public static class Greetings {
        @Bean
        public Greeting greeting() {
            return new Greeting("From the factory");
        }

        @Bean
        public Clock clock() {
            return Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        }
    }

    @Service
    public static class Recovery {
        @ExceptionCatch(value = IllegalStateException.class, defaultValue = "recovered", silent = true)
        public String read() {
            throw new IllegalStateException("Fixture failure");
        }
    }

    @CmdExecutor(alias = "splitexternal", description = "Split-layout external command")
    public static class HelloCommand extends BaseCommandExecutor {
        private static int calls;

        public static int calls() {
            return calls;
        }

        @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
        @CmdMapping(format = "hello")
        public void hello(@CmdSender Player player) {
            calls++;
            player.sendMessage(Component.text("Hello from the external plugin"));
        }

        @Override
        protected void handleHelp(CommandSender sender) {
            sender.sendMessage(Component.text("/splitexternal hello"));
        }
    }

    @EventListener
    public static class SneakListener implements Listener {
        @EventHandler
        public void onSneak(PlayerToggleSneakEvent event) {
            event.setCancelled(true);
        }
    }
}
