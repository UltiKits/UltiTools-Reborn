package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.EnabledBy;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.scheduling.StopSignal;
import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExpEvent;

/** One feature of an external plugin, switched as a whole by the {@code enabled} setting. */
@CmdExecutor(alias = "switchedprobe")
@EnabledBy(config = ProbeSettings.class, key = "enabled")
public class SwitchedProbe extends BaseCommandExecutor {
    public int runs;

    @CmdMapping(format = "go")
    public void go() {
        runs++;
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("help");
    }

    @EventListener
    @EnabledBy(config = ProbeSettings.class, key = "enabled")
    public static class Events implements Listener {
        public int runs;

        @EventHandler
        public void onExperience(BlockExpEvent event) {
            runs++;
        }
    }

    @Service
    public static class Task {
        public int runs;
        public StopSignal last;

        @Scheduled(config = ProbeSettings.class, enabledKey = "enabled", delay = 1, period = 10)
        public void tick(StopSignal stop) {
            runs++;
            last = stop;
        }
    }
}
