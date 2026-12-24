package example.externalplugin;

import com.ultikits.ultitools.api.UltiToolsAPI;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

/** An ordinary Paper-loaded plugin using only published APIs. */
public final class FixturePlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
        FixtureRow row = new FixtureRow();
        row.setId(FixtureRow.EXAMPLE_ID);
        UltiToolsAPI.getDataOperator(this, FixtureRow.class).insert(row);
        getServer().getCommandMap().register("testkit", new BrokenCommand());
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }

    /** An ordinary Bukkit command whose body fails. */
    private static final class BrokenCommand extends Command {
        BrokenCommand() {
            super("testkitbrokencommand");
        }

        @Override
        public boolean execute(CommandSender sender, String label, String[] arguments) {
            throw new IllegalStateException("no storage");
        }
    }
}
