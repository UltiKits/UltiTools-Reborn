package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import org.bukkit.command.CommandSender;

/** A plugin's command and task that take their timing from {@link ProbeDurations}. */
@CmdExecutor(alias = "durationprobe")
@CmdTarget(CmdTarget.CmdTargetType.PLAYER)
public class DurationProbe extends BaseCommandExecutor {
    public int runs;

    @Override
    protected void handleHelp(CommandSender sender) {
        throw new AssertionError("The test must invoke the mapped command");
    }

    @CmdMapping(format = "go")
    @CmdCD(config = ProbeDurations.class, key = "cooldown")
    public void go() {
        runs++;
    }

    @Service
    public static class Task {
        public int runs;

        @Scheduled(config = ProbeDurations.class, periodKey = "every", delay = 1)
        public void tick() {
            runs++;
        }
    }
}
