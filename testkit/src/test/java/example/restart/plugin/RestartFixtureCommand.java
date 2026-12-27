package example.restart.plugin;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

@CmdExecutor(alias = "testkitrestartfixture")
public class RestartFixtureCommand extends BaseCommandExecutor {
    @CmdMapping(format = "store <label>")
    public void store(@CmdSender CommandSender sender, @CmdParam("label") String label) {
        plugin().stored().insert(new StoredNote(label));
    }

    /** The control: nothing ever saves this one. */
    @CmdMapping(format = "remember <label>")
    public void remember(@CmdSender CommandSender sender, @CmdParam("label") String label) {
        plugin().unsaved.add(label);
    }

    @CmdMapping(format = "crash-before-commit <label>")
    public void crashBeforeCommit(@CmdSender CommandSender sender, @CmdParam("label") String label) throws Exception {
        plugin().stored().transaction(() -> {
            plugin().stored().insert(new StoredNote(label));
            Runtime.getRuntime().halt(1);
            return null;
        });
    }

    @CmdMapping(format = "fail-on-disable")
    public void failOnDisable(@CmdSender CommandSender sender) {
        plugin().failOnDisable = true;
    }

    @CmdMapping(format = "list")
    public void list(@CmdSender CommandSender sender) {
        plugin().stored().getAll().forEach(note -> sender.sendMessage("stored " + note.getLabel()));
        plugin().unsaved.forEach(label -> sender.sendMessage("unsaved " + label));
    }

    private static RestartFixturePlugin plugin() {
        return JavaPlugin.getPlugin(RestartFixturePlugin.class);
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("Usage: /testkitrestartfixture store|remember|crash-before-commit|fail-on-disable|list");
    }
}
