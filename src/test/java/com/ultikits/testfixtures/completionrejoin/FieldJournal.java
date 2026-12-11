package com.ultikits.testfixtures.completionrejoin;

import java.util.List;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;

@CmdExecutor(alias = "fieldjournal", permission = FieldJournal.PERMISSION)
@CmdTarget(CmdTarget.CmdTargetType.PLAYER)
public class FieldJournal extends BaseCommandExecutor {
    public static final String PERMISSION = "ultitools.uat.fieldjournal";
    public static final String PROVIDER = "@reconnect-test-sites";
    public static final List<String> SITES = List.of("forest", "river", "mountain");

    @PostConstruct
    void registerSiteCompleter() {
        TabCompletionManager.getInstance().register(PROVIDER, context -> sitesForPrefix(context.getPartialArg()));
        Bukkit.getLogger().info("auto-registration-bean-scanned");
    }

    public static List<String> sitesForPrefix(String prefix) {
        return SITES.stream().filter(site -> site.startsWith(prefix)).toList();
    }

    @CmdMapping(format = "record <site>")
    public void record(@CmdSender Player player, @CmdParam(value = "site", suggest = PROVIDER) String site) {
        player.sendMessage(site);
    }

    @Override
    protected void handleHelp(CommandSender sender) {
        sender.sendMessage("/fieldjournal record <site>");
    }
}
