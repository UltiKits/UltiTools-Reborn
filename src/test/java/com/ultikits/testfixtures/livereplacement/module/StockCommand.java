package com.ultikits.testfixtures.livereplacement.module;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdSender;
import org.bukkit.command.CommandSender;

/** Registered by hand in {@link StockModule#registerSelf()}. */
@CmdExecutor(alias = {"livestock", "ls"}, manualRegister = true)
public class StockCommand extends BaseCommandExecutor {
    private final UltiToolsPlugin module;

    public StockCommand(UltiToolsPlugin module) {
        this.module = module;
    }

    @CmdMapping(format = "version")
    public void version(@CmdSender CommandSender sender) {
        sender.sendMessage(module.getVersion());
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("help");
    }
}
