package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import org.bukkit.command.CommandSender;

@CmdExecutor(alias = "boundprobe")
@CmdTarget(CmdTarget.CmdTargetType.PLAYER)
public class BoundCooldownProbe extends BaseCommandExecutor {
    public int runs;

    @Override
    protected void handleHelp(CommandSender sender) {
        throw new AssertionError("The test must invoke the mapped command");
    }

    @CmdMapping(format = "go")
    @CmdCD(config = ProbeSettings.class, key = "bindingSeconds")
    public void go() {
        runs++;
    }
}
