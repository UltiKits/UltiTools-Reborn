package fixture.external;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.services.RecipeService;
import com.ultikits.ultitools.websocket.CloudPlayerLinks;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;

/** Observations made by components of an ordinary plugin, without access to its container. */
@Service
public class AssemblyProbe {
    public final Plugin constructorOwner;
    public final Operations operations;
    @Autowired public Plugin fieldOwner;
    @Autowired public CloudPlayerLinks playerLinks;
    @Autowired public SensitiveCommandRegistry sensitiveCommands;
    @Autowired public RecipeService recipes;

    public AssemblyProbe(Plugin owner, Operations operations, ExternalFixturePlugin main) {
        this.constructorOwner = owner;
        this.operations = operations;
        main.probe = this;
    }

    public BukkitTask schedule() {
        return Bukkit.getScheduler().runTaskTimer(constructorOwner, () -> {}, 1, 1);
    }

    public Listener listen() {
        var listener = new MarkerListener();
        Bukkit.getPluginManager().registerEvents(listener, fieldOwner);
        return listener;
    }

    public static class MarkerListener implements Listener {
        @EventHandler
        public void onSneak(PlayerToggleSneakEvent event) {
            // Registration identity, not event delivery, is under test.
        }
    }

    @Service
    public static class Operations {
        @Transactional
        public void writeThenFail(DataOperator<ExternalEntry> rows, ExternalEntry entry) {
            rows.insert(entry);
            throw new IllegalStateException("after insert");
        }

        @ExceptionCatch(value = IllegalStateException.class, defaultValue = "handled", silent = true)
        public String recover() {
            throw new IllegalStateException("recoverable");
        }
    }

    /** Only this class is omitted from the control JAR. */
    @Configuration
    public static class EagerConfiguration {
        @Autowired public Operations operations;
    }
}
