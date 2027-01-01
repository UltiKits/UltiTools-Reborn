package org.example.ultitools.external.report;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdConfirm;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.RunAsync;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.exceptions.Refusal;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;

@CmdExecutor(alias = "report")
public class ReportCommand extends BaseCommandExecutor {
    @Autowired private JavaPlugin plugin;
    @Autowired private Messages messages;

    @RunAsync
    @CmdCD(30)
    @CmdMapping(format = "<player> <reason...>")
    public void report(@CmdSender CommandSender sender, @CmdParam("player") Player player,
                       @CmdParam("reason") String reason) {
        if (reason.isBlank()) {
            throw Refusal.of(messages.text("report.no-reason"));
        }
        reports().insert(new Report(player.getName(), reason));
        messages.sendPath(sender, "report.saved", Arg.string("player", player.getName()));
    }

    @RunAsync
    @CmdMapping(format = "list", permission = "report.staff")
    public void list(@CmdSender CommandSender sender) {
        for (Report report : reports().query().orderByDesc("created").limit(5).list()) {
            messages.sendPath(sender, "report.line",
                    Arg.string("player", report.getPlayer()),
                    Arg.string("reason", report.getReason()));
        }
    }

    @RunAsync
    @CmdConfirm
    @CmdMapping(format = "clear <player>", permission = "report.staff")
    public void clear(@CmdSender CommandSender sender, @CmdParam("player") String player) {
        int removed = reports().query().where("player").eq(player).delete();
        messages.sendPath(sender, "report.cleared", Arg.number("count", removed));
    }

    private DataOperator<Report> reports() {
        return UltiToolsAPI.getDataOperator(plugin, Report.class);
    }
}
