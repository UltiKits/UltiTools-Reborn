package fixture.external;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;

/** External plugin command that leaves its help to the framework: {@code /kitexternalhelp help}. */
@CmdExecutor(alias = "kitexternalhelp")
public class GeneratedHelpCommand extends BaseCommandExecutor {
    @CmdMapping(format = "send <message>", description = "kitexternalfixture:help.send")
    public void send(@CmdParam("message") String message) { /* Only listed. */ }

    @CmdMapping(format = "purge", permission = "kitexternalhelp.purge", description = "kitexternalfixture:help.purge")
    public void purge() { /* Only listed. */ }
}
