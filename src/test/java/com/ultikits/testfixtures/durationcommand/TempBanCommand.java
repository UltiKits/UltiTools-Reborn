package com.ultikits.testfixtures.durationcommand;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.command.CommandSender;

/** Written as a module or a connected external plugin would write it, with public API only. */
@CmdExecutor(alias = {"tempban"}, description = "Duration fixture command")
public class TempBanCommand extends BaseCommandExecutor {
    private final List<Duration> received = new ArrayList<>();
    private final Messages messages;

    public TempBanCommand(Messages messages) { this.messages = messages; }

    public List<Duration> received() { return received; }

    @CmdMapping(format = "<player> <time>")
    public void ban(@CmdSender CommandSender sender, @CmdParam("player") String player, @CmdParam("time") Duration time) {
        received.add(time);
        messages.send(sender, messages.key("remaining"), Arg.duration("left", time));
    }

    @CmdMapping(format = "<player> permanent")
    public void banForever(@CmdSender CommandSender sender, @CmdParam("player") String player) {
        messages.send(sender, messages.key("permanent"));
    }

    @CmdMapping(format = "steps <times...>")
    public void steps(@CmdSender CommandSender sender, @CmdParam("times") Duration[] times) {
        received.addAll(List.of(times));
    }

    @Override protected void handleHelp(CommandSender sender) { /* The usage reply is enough. */ }
}
