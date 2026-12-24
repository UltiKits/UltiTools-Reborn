package fixture.inprocess;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;

/** Module command that leaves its help to the framework: {@code /kithelp help}. */
@CmdExecutor(alias = "kithelp")
public class GeneratedHelpCommand extends BaseCommandExecutor {
    @CmdMapping(format = "send <message>", description = "inprocessfixture:help.send")
    public void send(@CmdParam("message") String message) { /* Only listed. */ }

    @CmdMapping(format = "purge", permission = "kithelp.purge", description = "inprocessfixture:help.purge")
    public void purge() { /* Only listed. */ }
}
