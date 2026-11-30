package fixture.external;

import com.ultikits.ultitools.annotations.Service;
import io.papermc.paper.plugin.configuration.PluginMeta;
import io.papermc.paper.plugin.lifecycle.event.LifecycleEventOwner;
import java.util.List;
import net.kyori.adventure.key.Namespaced;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.plugin.java.JavaPlugin;

/** A single scanned candidate for every superinterface of Plugin; not itself a Plugin. */
@Service
public class AuthorHandlers implements TabExecutor, LifecycleEventOwner, Namespaced {
    private final JavaPlugin owner;

    public AuthorHandlers(JavaPlugin owner) {
        this.owner = owner;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of();
    }

    @Override
    public PluginMeta getPluginMeta() {
        return owner.getPluginMeta();
    }

    @Override
    public String namespace() {
        return owner.namespace();
    }
}
