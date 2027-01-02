package example.inplugins.module;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;

@CmdExecutor(alias = "testkitinplugins")
public class InPluginsFixtureCommand extends BaseCommandExecutor {
    @Autowired
    private InPluginsFixtureModule module;
    @Autowired
    private InPluginsFixtureConfig config;

    @CmdMapping(format = "store <label>")
    public void store(@CmdParam("label") String label) {
        module.getDataOperator(StoredNote.class).insert(new StoredNote(label));
    }

    @CmdMapping(format = "list")
    public void list(@CmdSender CommandSender sender) {
        sender.sendMessage("config " + config.label());
        module.getDataOperator(StoredNote.class).getAll().forEach(note -> sender.sendMessage("stored " + note.getLabel()));
    }

    /** {@code /upm} replies later, which only the real console still receives. */
    @CmdMapping(format = "upm-uninstall")
    public void upmUninstall() {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "upm uninstall " + module.getPluginName());
    }

    /** What a plugin manager does. */
    @CmdMapping(format = "disable")
    public void disable() {
        Bukkit.getPluginManager().disablePlugin(Bukkit.getPluginManager().getPlugin(module.getPluginName()));
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("Usage: /testkitinplugins store|list|upm-uninstall|disable");
    }
}
