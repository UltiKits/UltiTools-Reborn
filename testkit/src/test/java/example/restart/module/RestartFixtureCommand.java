package example.restart.module;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import org.bukkit.command.CommandSender;

@CmdExecutor(alias = "testkitrestartmodule")
public class RestartFixtureCommand extends BaseCommandExecutor {
    @Autowired
    private RestartFixtureModule module;

    @CmdMapping(format = "store <label>")
    public void store(@CmdSender CommandSender sender, @CmdParam("label") String label) {
        module.getDataOperator(StoredNote.class).insert(new StoredNote(label));
    }

    /** The control: nothing ever saves this one. */
    @CmdMapping(format = "remember <label>")
    public void remember(@CmdSender CommandSender sender, @CmdParam("label") String label) {
        module.unsaved.add(label);
    }

    @CmdMapping(format = "fail-on-unregister")
    public void failOnUnregister(@CmdSender CommandSender sender) {
        module.failOnUnregister = true;
    }

    @CmdMapping(format = "list")
    public void list(@CmdSender CommandSender sender) {
        module.getDataOperator(StoredNote.class).getAll().forEach(note -> sender.sendMessage("stored " + note.getLabel()));
        module.unsaved.forEach(label -> sender.sendMessage("unsaved " + label));
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("Usage: /testkitrestartmodule store|remember|fail-on-unregister|list");
    }
}
